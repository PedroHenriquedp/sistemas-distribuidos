"""Teste opcional com servidor isolado, duas candidaturas e workers em JVMs reais."""
import csv
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import time

projeto = Path(__file__).resolve().parents[1]
zk = Path(os.environ.get("ZK", r"C:\temp\apache-zookeeper-3.9.7-bin")).resolve()
java = str(Path(os.environ["JAVA_HOME"]) / "bin" / "java") if "JAVA_HOME" in os.environ else "java"
cp = os.pathsep.join(map(str, [projeto / "build", zk / "lib" / "*"]))
base = [java, "-Dlogback.configurationFile=" + str(projeto / "logback.xml"), "-cp", cp]
mes = "2026-11"


def aguardar(condicao):
    limite = time.monotonic() + 50
    while time.monotonic() < limite:
        if condicao():
            return
        time.sleep(0.1)
    raise TimeoutError("O cenário não avançou dentro de 50 segundos")


with tempfile.TemporaryDirectory() as pasta:
    raiz = Path(pasta)
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        porta = s.getsockname()[1]
    ambiente = dict(os.environ, ZK_SERVIDOR=f"127.0.0.1:{porta}")
    cfg = raiz / "zoo.cfg"
    cfg.write_text(f"tickTime=2000\ndataDir={raiz.as_posix()}/dados\nclientPort={porta}\n"
                   "clientPortAddress=127.0.0.1\nadmin.enableServer=false\n", encoding="ascii")
    processos = []

    def iniciar(nome, argumentos):
        with (raiz / nome).open("w") as log:
            processo = subprocess.Popen(base + argumentos, cwd=raiz, env=ambiente,
                                       stdout=log, stderr=subprocess.STDOUT)
        processos.append(processo)
        return processo

    def log(nome):
        return (raiz / nome).read_text(errors="replace")

    def comando(acao, sucesso=True):
        resultado = subprocess.run(base + ["Folha", acao, mes], cwd=raiz, env=ambiente,
                                   capture_output=True, text=True, timeout=20)
        assert (resultado.returncode == 0) == sucesso, resultado
        return resultado.stdout

    def pronto():
        try:
            with socket.create_connection(("127.0.0.1", porta), timeout=1):
                return True
        except OSError:
            return False

    try:
        iniciar("servidor", ["org.apache.zookeeper.server.ZooKeeperServerMain", str(cfg)])
        aguardar(pronto)
        print(comando("iniciar"))
        comando("iniciar", False)
        comando("exportar", False)
        primeiro = iniciar("lider1", ["Folha", "lider", mes])
        aguardar(lambda: "LIDER " in log("lider1"))
        segundo = iniciar("lider2", ["Folha", "lider", mes])
        aguardar(lambda: "Aguardando antecessor" in log("lider2"))
        lento = iniciar("lento", ["Folha", "worker", mes, "60000"])
        aguardar(lambda: "LOCK " in log("lento"))
        workers = [iniciar(nome, ["Folha", "worker", mes, "350"]) for nome in ("a", "b")]
        aguardar(lambda: "7/8" in log("lider1"))
        assert "CALCULO" in comando("estado")
        lento.kill()
        aguardar(lambda: "Fase AUDITORIA" in log("lider1"))
        primeiro.kill()
        for processo in [segundo] + workers:
            assert processo.wait(timeout=60) == 0
        assert "Fase FECHADA" in log("lider2")
        print(comando("estado"))
        comando("exportar")
        comando("exportar", False)
        with (raiz / f"remessa-{mes}.csv").open() as arquivo:
            linhas = list(csv.DictReader(arquivo, delimiter=";"))
        assert [linha["id"] for linha in linhas] == [f"F0{i}" for i in range(1, 9)]
        for i, linha in enumerate(linhas, 1):
            assert int(linha["liquido_centavos"]) == 182000 + 17500 * i
        print("OK: duas falhas, oito pagamentos simulados distintos e valores conferidos.")
    finally:
        for processo in processos:
            if processo.poll() is None:
                processo.kill()
            processo.wait()
        for nome in ("lider1", "lider2", "lento", "a", "b", "servidor"):
            if (raiz / nome).exists():
                print(nome, log(nome)[-1800:])
