# Fechamento distribuído de folha de pagamento

Projeto de Sistemas Distribuídos (MCTA025, UFABC). Várias JVMs calculam e conferem a folha de uma competência. O ZooKeeper 3.9.7 distribui as tarefas, controla o acesso a cada holerite e elege quem pode liberar as etapas. Ao final, o grupo pode exportar uma remessa CSV simulada.

O exemplo usa oito funcionários fictícios de TI e RH. Todos os valores estão em centavos. Os descontos são dados de entrada fictícios e a remessa serve para demonstração acadêmica.

## Preparação no Windows

Instale o JDK 21 e extraia a distribuição binária do ZooKeeper em `C:\temp\apache-zookeeper-3.9.7-bin`. Configure JAVA_HOME para o JDK ou disponibilize java e javac no PATH. Os comandos abaixo usam PowerShell na pasta deste projeto.

Na primeira execução, prepare o servidor. Se já existir zoo.cfg, confira o diretório de dados e a porta da sua instalação. Para uma instalação nova, o exemplo abaixo cria a configuração local.

~~~powershell
$zk = 'C:\temp\apache-zookeeper-3.9.7-bin'
if (!(Test-Path "$zk\conf\zoo.cfg")) {
    @('tickTime=2000','dataDir=C:/temp/folha-zk-dados','clientPort=2181','clientPortAddress=127.0.0.1') |
        Set-Content "$zk\conf\zoo.cfg" -Encoding ASCII
}
& "$zk\bin\zkServer.cmd"
~~~

Mantenha o servidor aberto. Em outro terminal, compile uma vez e abra a competência.

~~~powershell
.\folha.bat compilar
.\folha.bat iniciar 2026-11
~~~

O script usa os JARs da instalação. Para outro caminho, defina a variável de ambiente ZK em cada terminal. Para outro servidor, defina ZK_SERVIDOR, por exemplo `$env:ZK_SERVIDOR = '192.168.1.20:2181'`. Nesse caso, configure o servidor para aceitar os clientes da rede do laboratório. Todos os processos da demonstração devem usar o mesmo serviço e a mesma competência.

## Demonstração com falhas

Abra cada processo em um terminal próprio. Use o comando de estado quantas vezes quiser.

| Terminal | Comando | O que observar |
| --- | --- | --- |
| A | `.\folha.bat lider 2026-11` | O primeiro candidato anuncia LIDER e acompanha a barreira de cálculo. |
| B | `\.\folha.bat lider 2026-11` | O segundo observa o antecessor e aguarda a sucessão. |
| C | `\.\folha.bat worker 2026-11 60000` | O worker lento reserva um funcionário. Espere aparecer LOCK. |
| D e E | `\.\folha.bat worker 2026-11 2000` | Inicie uma instância em cada terminal. Elas processam os outros funcionários em paralelo. |
| F | `\.\folha.bat estado 2026-11` | Veja candidatos, fila, locks, holerites e confirmações da auditoria. |

1. Quando A mostrar 7/8, interrompa C com Ctrl+C antes que os 60 segundos terminem. Confirme o encerramento do lote do Windows se solicitado. Um worker recupera a tarefa assim que a sessão libera o lock. Se perder a janela de tempo, repita com outro mês e uma pausa maior.
2. Assim que A liberar a auditoria, interrompa A. B assume após a remoção da candidatura anterior. Os workers continuam e o novo líder consulta os resultados persistidos. A segunda barreira libera a remessa quando todos os oito registros passam pela conferência.
3. Consulte o estado e execute `\.\folha.bat exportar 2026-11`. Confira o arquivo `remessa-2026-11.csv`. O líquido esperado é R$ 20.860,00. A exportação preserva um arquivo existente com o mesmo nome.
4. Para repetir, escolha outra competência em formato AAAA-MM em todos os comandos. A inicialização rejeita uma competência existente. Os processos terminam após o fechamento. O último candidato pode assumir brevemente para constatar que a folha já fechou.

O último argumento do worker é a pausa por tarefa em milissegundos. O padrão é 1500. Também é possível executar o fluxo completo com um líder e um worker.

Para inspecionar diretamente pelo ZooKeeper, abra `C:\temp\apache-zookeeper-3.9.7-bin\bin\zkCli.cmd` e use `ls -R /folha/2026-11`, `get /folha/2026-11/fase` e `get /folha/2026-11/remessa`.

## Teste de integração

Após compilar, execute `python testes/integracao.py` com Python 3.10 ou superior e o mesmo JDK. O teste inicia um servidor temporário em uma porta local livre, interrompe duas JVMs, verifica a sucessão, confere cada valor do CSV e encerra os processos. Ele imprime os logs no terminal e descarta os dados temporários.

O [guia de implementação](COMO_FUNCIONA.md) explica os algoritmos, a origem nas práticas, as garantias e os limites do exemplo.
