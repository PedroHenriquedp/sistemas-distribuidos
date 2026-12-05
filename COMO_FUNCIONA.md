# Como construímos a folha distribuída

A folha fecha uma competência por vez dentro de cada diretório do ZooKeeper. Cada processo recebe o mês pela linha de comando. Isso permite demonstrar o mesmo programa com processos independentes no Windows e também executar meses diferentes sem misturar os dados.

O [README](README.md) contém os comandos. A implementação tem dois arquivos Java. [Coordenacao.java](src/Coordenacao.java) cuida da sessão, dos eventos, das operações sobre znodes e da ordem dos concorrentes. [Folha.java](src/Folha.java) contém os comandos, o cálculo e as regras de transição.

## O que veio das aulas

| Material original | Como foi adaptado |
| --- | --- |
| Prática 3, DataMonitor e Executor | Mantivemos a ideia de reagir a notificações do ZooKeeper e consultar novamente o estado. O callback acorda as threads locais. O processamento acontece fora do callback. |
| Prática 4, SyncPrimitive.Queue | Mantivemos os filhos persistentes sequenciais. Cada item guarda o ID do funcionário. Adiamos a remoção até a confirmação do resultado. |
| Prática 4, SyncPrimitive.Lock | Cada concorrente cria um filho efêmero sequencial e observa o antecessor imediato. O lock pertence a um funcionário de uma competência. Guardamos o caminho completo devolvido por create para liberar exatamente a nossa participação. |
| Prática 4, SyncPrimitive.Barrier | A espera continua baseada em getChildren com watch. A condição de abertura agora depende de resultados persistentes de todos os funcionários esperados. Assim, um worker pode processar vários funcionários e sair sem desfazer progresso. |
| Prática 5, SyncPrimitive.Leader | O menor candidato sequencial assume a coordenação. Reutilizamos a ordenação do lock, com prefixo uniforme e sufixo completo. O primeiro filho na ordem representa o líder. A saída do processo pode ser provocada durante a demonstração. |
| Scripts das práticas 3 a 5 | O arquivo folha.bat resolve o classpath em lib da instalação e compila os fontes em build. Há um comando de compilação separado para que os terminais possam executar simultaneamente. |

As práticas 1 e 2 introduzem concorrência, comunicação entre processos e serialização. Neste projeto, a API Java do ZooKeeper faz a comunicação e os dados são codificados em UTF-8, como nos exemplos de coordenação das práticas seguintes. O único arquivo de configuração da aplicação, logback.xml, reduz as mensagens da biblioteca para facilitar a leitura da demonstração.

## Estado compartilhado

Para novembro de 2026, todos os caminhos abaixo ficam sob `/folha/2026-11`.

| Caminho | Conteúdo e duração |
| --- | --- |
| fase | CALCULO, AUDITORIA ou FECHADA. A versão muda a cada transição. |
| cadastro/F01 | Departamento, salário, extras e descontos. O cadastro é fixo durante a execução. |
| fila/item-… | ID a processar. O item persiste até a confirmação. |
| locks/F01/n-… | Participação efêmera no lock. O dado identifica o PID local para diagnóstico. |
| eleicao/n-… | Candidatura efêmera. O nome sequencial determina a ordem, inclusive entre máquinas com PIDs iguais. |
| holerites/F01 | Linha do holerite calculado. |
| auditados/F01 | Linha conferida na segunda fase. |
| remessa | Conteúdo CSV consolidado e persistente, disponível após o fechamento. |

Os caminhos de funcionários se repetem para F01 até F08. O ZooKeeper pode devolver os filhos em qualquer ordem. O código os ordena antes de escolher candidatos ou percorrer a fila. Os nomes sequenciais de cada pasta usam um prefixo comum e a largura padrão do contador nos valores da demonstração.

## Da abertura à remessa

1. **Abertura.** O comando iniciar cria a estrutura do mês, o cadastro e os oito itens na mesma transação multi. A raiz compartilhada /folha pode existir previamente. Uma segunda abertura do mês falha sem duplicar tarefas.
2. **Distribuição.** O worker percorre os itens por sequência e procura o primeiro funcionário livre. Pode pular um item ocupado. Dessa forma, a conclusão dos cálculos pode ocorrer em ordem diferente da criação das tarefas.
3. **Exclusão mútua.** Dois workers podem observar o mesmo funcionário livre. Ambos entram na disputa por seu lock. Somente o primeiro executa a região crítica. Quando chega sua vez, o sucessor verifica se a tarefa ainda existe. O worker libera o caminho adquirido no bloco finally. Se a JVM cair, a sessão perde os filhos efêmeros quando o servidor constata seu encerramento.
4. **Cálculo.** O líquido é base mais extras menos descontos. Para F01, são 215000 + 3000 − 18500 = 199500 centavos. O worker confirma o resultado e remove a tarefa na mesma transação. A confirmação verifica também a presença do lock e a versão da fase. Um resultado anterior igual pode ser reaproveitado. Uma divergência interrompe o processamento daquele worker e conserva a pendência.
5. **Primeira barreira.** O líder compara os IDs dos holerites com o cadastro e verifica se a fila esvaziou. Então muda a fase e enfileira a auditoria em uma única transação. Um cadastro incompleto impede o avanço.
6. **Conferência.** Os workers recalculam os valores a partir do cadastro, comparam a linha com o holerite persistido e confirmam o registro em auditados. A conferência detecta divergências de dados. Como usa a mesma fórmula, um erro comum à fórmula precisa ser detectado por uma verificação independente, como a do teste de integração.
7. **Segunda barreira.** O líder aguarda todos os IDs auditados e a fila vazia. Soma por departamento, imprime os totais e grava a remessa junto com a mudança para FECHADA. A transação verifica a candidatura e a versão da fase. O resultado esperado é R$ 9.030,00 para TI e R$ 11.830,00 para RH.
8. **Exportação.** O comando exportar copia o conteúdo consolidado para um CSV local com separador ponto e vírgula e valores inteiros em centavos. A criação exclusiva do arquivo evita sobrescrever uma exportação anterior.

## O que acontece quando um processo cai

**Worker antes da confirmação.** O item permanece na fila e pode ser retomado depois que o lock desaparecer. O cálculo pode ser repetido. Há um único caminho de resultado por funcionário e fase. Se a transação já tiver sido confirmada, resultado e remoção do item já estão registrados juntos.

**Líder entre as barreiras.** O sucessor recebe o evento de remoção do antecessor, consulta a ordem e lê a fase persistida. Se a auditoria já começou, acompanha os auditados existentes. A mudança de fase e a criação das tarefas são atômicas, o que permite distinguir se o líder anterior chegou a concluir a transição. Pelo mesmo motivo, o fechamento e a publicação da remessa aparecem juntos.

**Candidato intermediário.** Quando o antecessor desaparece, o próximo candidato consulta a lista novamente. Ele pode precisar observar um novo antecessor. Se o anterior já sumiu ao registrar exists, o laço reavalia imediatamente.

**Notificações.** Os watches padrão disparam uma vez. Antes de ler a condição, o processo guarda um contador local de eventos. Ao receber um evento, incrementa o contador e acorda quem espera. Se o evento chegar entre a leitura e a espera, a mudança do contador impede que a thread durma indefinidamente por ter perdido a notificação. A cada volta, o código relê a condição e registra os watches necessários.

## Alcance da demonstração

A aplicação simula folha, auditoria e remessa. Os descontos são fictícios. A exportação é um CSV acadêmico, sem integração bancária ou fiscal. A recuperação usa a duração da sessão do ZooKeeper. Um worker lento com sessão ativa continua segurando seu lock. Se uma JVM encerrar por perda de sessão ou erro de conexão, reinicie o respectivo comando para recompor os participantes.

A demonstração usa um servidor local e vários clientes. A eleição implementada escolhe o coordenador da folha. A disponibilidade do próprio serviço ZooKeeper depende da instalação utilizada. Como nas práticas, os znodes usam OPEN_ACL_UNSAFE em ambiente de laboratório com dados fictícios.

O tamanho do cadastro é deliberadamente pequeno para acompanhar os eventos no terminal. A abertura e a transição criam lotes em uma só transação, e o CSV inteiro cabe em um znode. O cenário de 500 mil funcionários das orientações exigiria particionar o trabalho e guardar os dados volumosos em armazenamento externo.

O [teste de integração](testes/integracao.py) reproduz a interrupção de um worker com o lock adquirido e a queda do líder após a primeira barreira. A verificação compara os oito IDs e os líquidos com uma expressão independente, além de testar a rejeição da reabertura, da exportação antecipada e da sobrescrita do CSV.
