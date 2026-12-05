import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.apache.zookeeper.*;
import org.apache.zookeeper.data.Stat;

public final class Folha {
    private final Coordenacao c;
    private final String raiz;
    private final String fase;

    Folha(Coordenacao c, String competencia) {
        this.c = c;
        raiz = "/folha/" + competencia;
        fase = raiz + "/fase";
    }

    void iniciar() throws Exception {
        c.pasta("/folha");
        List<Op> lote = new ArrayList<>();
        lote.add(Coordenacao.criar(raiz, ""));
        for (String pasta : List.of("cadastro", "fila", "locks", "eleicao", "holerites", "auditados"))
            lote.add(Coordenacao.criar(raiz + "/" + pasta, ""));
        lote.add(Coordenacao.criar(fase, "CALCULO"));
        for (int i = 1; i <= 8; i++) {
            String id = "F0" + i;
            // Departamento, salário base, extras e descontos fictícios em centavos.
            String dados = (i <= 4 ? "TI" : "RH") + ";" + (200000 + i * 15000)
                    + ";" + (i * 3000) + ";" + (18000 + i * 500);
            lote.add(Coordenacao.criar(raiz + "/cadastro/" + id, dados));
            lote.add(Coordenacao.criar(raiz + "/locks/" + id, ""));
            lote.add(Coordenacao.enfileirar(raiz, id));
        }
        c.zk.multi(lote);
        System.out.println("Competencia aberta com 8 funcionarios em " + raiz);
    }

    List<String> filhos(String pasta, boolean observar) throws Exception {
        List<String> nomes = c.zk.getChildren(raiz + "/" + pasta, observar);
        Collections.sort(nomes);
        return nomes;
    }

    String calcular(String id) throws Exception {
        String dados = c.ler(raiz + "/cadastro/" + id);
        String[] campos = dados.split(";");
        long liquido = Long.parseLong(campos[1]) + Long.parseLong(campos[2]) - Long.parseLong(campos[3]);
        if (liquido < 0) throw new IllegalStateException("Liquido negativo para " + id);
        return id + ";" + dados + ";" + liquido;
    }

    void processar(String item, String id, int pausa) throws Exception {
        String trava = c.participar(raiz + "/locks/" + id);
        try {
            c.aguardarVez(trava);
            if (c.zk.exists(item, false) == null) return;
            Stat versao = new Stat();
            String etapa = new String(c.zk.getData(fase, false, versao), StandardCharsets.UTF_8);
            boolean calculo = etapa.equals("CALCULO");
            if (!calculo && !etapa.equals("AUDITORIA")) return;
            String destino = raiz + (calculo ? "/holerites/" : "/auditados/") + id;
            System.out.println("LOCK " + trava + " | " + etapa + " | " + item);
            Thread.sleep(pausa);
            String linha = calcular(id);
            if (!calculo && !linha.equals(c.ler(raiz + "/holerites/" + id)))
                throw new IllegalStateException("Divergencia no holerite " + id);
            List<Op> confirmar = new ArrayList<>();
            confirmar.add(Op.check(trava, 0));
            confirmar.add(Op.check(fase, versao.getVersion()));
            if (c.zk.exists(destino, false) == null)
                confirmar.add(Coordenacao.criar(destino, linha));
            else if (!linha.equals(c.ler(destino)))
                throw new IllegalStateException("Resultado conflitante para " + id);
            confirmar.add(Op.delete(item, 0));
            c.zk.multi(confirmar);
            System.out.println("Confirmado " + etapa + " " + linha);
        } finally {
            c.zk.delete(trava, -1);
        }
    }

    void trabalhar(int pausa) throws Exception {
        while (true) {
            long antes = c.marca();
            String etapa = new String(c.zk.getData(fase, true, null), StandardCharsets.UTF_8);
            if (etapa.equals("FECHADA")) return;
            boolean encontrou = false;
            for (String nome : filhos("fila", true)) {
                String item = raiz + "/fila/" + nome;
                String id;
                try {
                    id = c.ler(item);
                } catch (KeeperException.NoNodeException consumido) {
                    continue;
                }
                // Pule itens ocupados para permitir trabalho paralelo. A trava decide em caso de corrida.
                if (!filhos("locks/" + id, true).isEmpty()) continue;
                processar(item, id, pausa);
                encontrou = true;
                break;
            }
            if (!encontrou) c.esperar(antes);
        }
    }

    void liderar() throws Exception {
        String candidato = c.participar(raiz + "/eleicao");
        System.out.println("Candidato " + candidato);
        c.aguardarVez(candidato);
        System.out.println("LIDER " + candidato);
        List<String> esperados = filhos("cadastro", false);
        while (true) {
            long antes = c.marca();
            Stat versao = new Stat();
            String etapa = new String(c.zk.getData(fase, false, versao), StandardCharsets.UTF_8);
            if (etapa.equals("FECHADA")) return;
            boolean calculo = etapa.equals("CALCULO");
            List<String> prontos = filhos(calculo ? "holerites" : "auditados", true);
            System.out.printf("Barreira %s %d/%d%n", etapa, prontos.size(), esperados.size());
            if (!prontos.equals(esperados) || !filhos("fila", true).isEmpty()) {
                c.esperar(antes);
                continue;
            }
            List<Op> transicao = new ArrayList<>();
            transicao.add(Op.check(candidato, 0));
            String proxima = calculo ? "AUDITORIA" : "FECHADA";
            transicao.add(Op.setData(fase, Coordenacao.bytes(proxima), versao.getVersion()));
            if (calculo) {
                for (String id : esperados) transicao.add(Coordenacao.enfileirar(raiz, id));
            } else {
                transicao.add(Coordenacao.criar(raiz + "/remessa", consolidar(esperados)));
            }
            c.zk.multi(transicao);
            System.out.println("Barreira liberada. Fase " + proxima);
        }
    }

    String consolidar(List<String> ids) throws Exception {
        StringBuilder csv = new StringBuilder("id;departamento;base_centavos;extras_centavos;descontos_centavos;liquido_centavos\n");
        Map<String, Long> totais = new TreeMap<>();
        for (String id : ids) {
            String linha = c.ler(raiz + "/auditados/" + id);
            String[] campos = linha.split(";");
            totais.merge(campos[1], Long.parseLong(campos[5]), Long::sum);
            csv.append(linha).append('\n');
        }
        System.out.println("Liquido por departamento em centavos " + totais);
        System.out.println("Total em centavos " + totais.values().stream().mapToLong(Long::longValue).sum());
        return csv.toString();
    }

    void estado() throws Exception {
        System.out.println(raiz + " " + c.ler(fase));
        for (String pasta : List.of("eleicao", "fila", "holerites", "auditados"))
            System.out.println(pasta + " " + filhos(pasta, false));
        for (String id : filhos("locks", false)) {
            List<String> donos = filhos("locks/" + id, false);
            if (!donos.isEmpty()) System.out.println("lock " + id + " " + donos);
        }
        if (c.zk.exists(raiz + "/remessa", false) != null)
            System.out.print(c.ler(raiz + "/remessa"));
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3)
            throw new IllegalArgumentException("Uso: iniciar|lider|worker|estado|exportar AAAA-MM [pausa_ms do worker]");
        String mes = java.time.YearMonth.parse(args[1]).toString();
        String servidor = System.getenv().getOrDefault("ZK_SERVIDOR", "127.0.0.1:2181");
        try (Coordenacao c = new Coordenacao(servidor)) {
            Folha folha = new Folha(c, mes);
            if (!args[0].equals("iniciar") && c.zk.exists(folha.fase, false) == null)
                throw new IllegalStateException("Execute iniciar para " + mes);
            switch (args[0]) {
                case "iniciar" -> folha.iniciar();
                case "lider" -> folha.liderar();
                case "worker" -> folha.trabalhar(args.length == 3 ? Integer.parseInt(args[2]) : 1500);
                case "estado" -> folha.estado();
                case "exportar" -> {
                    if (!c.ler(folha.fase).equals("FECHADA"))
                        throw new IllegalStateException("Aguarde as duas barreiras.");
                    Path arquivo = Path.of("remessa-" + mes + ".csv");
                    Files.writeString(arquivo, c.ler(folha.raiz + "/remessa"), StandardOpenOption.CREATE_NEW);
                    System.out.println(arquivo.toAbsolutePath());
                }
                default -> throw new IllegalArgumentException("Comando desconhecido " + args[0]);
            }
        }
    }
}
