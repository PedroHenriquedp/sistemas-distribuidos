import java.nio.charset.StandardCharsets;
import java.util.*;
import org.apache.zookeeper.*;
import org.apache.zookeeper.data.Stat;
import static org.apache.zookeeper.ZooDefs.Ids.OPEN_ACL_UNSAFE;

// Adaptado de DataMonitor (prática 3) e SyncPrimitive (práticas 4 e 5).
final class Coordenacao implements Watcher, AutoCloseable {
    final ZooKeeper zk;
    private long eventos;
    private boolean encerrada;

    Coordenacao(String servidor) throws Exception {
        zk = new ZooKeeper(servidor, 6000, this);
    }

    public synchronized void process(WatchedEvent evento) {
        switch (evento.getState()) {
            case Expired:
            case AuthFailed:
                encerrada = true;
                break;
            default:
                break;
        }
        eventos++;
        notifyAll();
    }

    synchronized long marca() {
        if (encerrada) throw new IllegalStateException("Sessao perdida. Reinicie o participante.");
        return eventos;
    }

    synchronized void esperar(long anterior) throws InterruptedException {
        while (marca() == anterior) wait();
    }

    static byte[] bytes(String texto) {
        return texto.getBytes(StandardCharsets.UTF_8);
    }

    String ler(String caminho) throws Exception {
        return new String(zk.getData(caminho, false, null), StandardCharsets.UTF_8);
    }

    void pasta(String caminho) throws Exception {
        try {
            zk.create(caminho, bytes(""), OPEN_ACL_UNSAFE, CreateMode.PERSISTENT);
        } catch (KeeperException.NodeExistsException existente) {
            // Outro processo pode ter criado a raiz.
        }
    }

    static Op criar(String caminho, String valor) {
        return Op.create(caminho, bytes(valor), OPEN_ACL_UNSAFE, CreateMode.PERSISTENT);
    }

    static Op enfileirar(String raiz, String id) {
        return Op.create(raiz + "/fila/item-", bytes(id), OPEN_ACL_UNSAFE,
                         CreateMode.PERSISTENT_SEQUENTIAL);
    }

    String participar(String pasta) throws Exception {
        return zk.create(pasta + "/n-", bytes(ProcessHandle.current().pid() + ""),
                         OPEN_ACL_UNSAFE, CreateMode.EPHEMERAL_SEQUENTIAL);
    }

    // O mesmo algoritmo ordena candidatos a líder e concorrentes de um holerite.
    void aguardarVez(String caminho) throws Exception {
        int barra = caminho.lastIndexOf('/');
        String pasta = caminho.substring(0, barra);
        String nome = caminho.substring(barra + 1);
        while (true) {
            long antes = marca();
            List<String> nomes = zk.getChildren(pasta, false);
            Collections.sort(nomes);
            int posicao = nomes.indexOf(nome);
            if (posicao < 0) throw new IllegalStateException("Candidatura perdida " + caminho);
            if (posicao == 0) return;
            String anterior = pasta + "/" + nomes.get(posicao - 1);
            if (zk.exists(anterior, true) != null) {
                System.out.println("Aguardando antecessor " + anterior);
                esperar(antes);
            }
        }
    }

    public void close() throws InterruptedException {
        zk.close();
    }
}
