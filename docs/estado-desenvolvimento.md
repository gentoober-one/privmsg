# Estado do desenvolvimento — 3 de dezembro de 2026

## Envio, áudio e convites — 8 de dezembro de 2026

As ações de preparar um texto e abrir um áudio usam executores próprios na interface. A fila de preparação de áudio tem limite e informa falha quando está ocupada. As operações ainda podem aguardar o monitor do backend, e a causa dos relatos nos aparelhos dos usuários não foi confirmada.

Convites Tor v1/v2 e Nostr v3 são assinados e guardados após criar a identidade local. A conexão é iniciada em segundo plano, e o endereço usado pelo transporte é comparado à identidade guardada. Um segundo convite Tor ainda pode aguardar outra inicialização em andamento. Na caixa postal, um acionamento ocorrido durante a sincronização agenda um sucessor limitado. Uma tentativa imediata malsucedida preserva a fila e deixa novas tentativas para eventos de rede, abertura ou agendamento periódico. Para uma entrega Tor pendente, o intervalo entre tentativas é limitado a 60–72 segundos, além do tempo de cada tentativa de conexão e do recebimento do recibo.

Com GnuPG e Tor reais no Linux, a conversa de teste confirmou entrega, recibo perdido, reinício e deduplicação. O reenvio após reinício demorou cerca de 256 segundos antes do novo limite de intervalo. Outro cliente Tor alcançou o serviço durante a espera. Em uma segunda execução com o novo limite, o reenvio foi confirmado em 22 segundos, sem duplicação. A causa da demora inicial permanece desconhecida, e a variação da rede impede atribuir a diferença somente ao ajuste.

No emulador Android 16, sondas de interface com backend sintético verificaram envio independente, abertura de áudio com outra tarefa bloqueada, saturação da fila e reprodução integral de WAV distorcido. Uma sonda com WorkManager real e backend sintético verificou os acionamentos atuais e legados. Essas sondas não testam comunicação entre dois celulares ou a migração de chaves reais. Os relatos de áudio, lentidão e convite permanecem pendentes de verificação física no [roteiro para dois Androids](ROTEIRO-TESTE-DOIS-ANDROIDS.md).

## Nova bateria em dois Androids — pendente de teste físico

O [roteiro manual para dois Androids](ROTEIRO-TESTE-DOIS-ANDROIDS.md) está preparado para execução pelos testadores. Nenhum celular físico foi utilizado na execução automatizada desta etapa. A queixa de áudio pendente permanece aberta até que o cenário seja testado nos aparelhos, com resultado e condições registrados no roteiro; sucesso de testes sintéticos não confirma sua resolução.

## Revisão local dos convites e da interface — 3 de dezembro de 2026

As alterações locais foram compiladas para arm64, assinadas com a chave de desenvolvimento existente e instaladas sobre o aplicativo no S20 FE sem limpar seus dados. O SHA-256 do APK instalado corresponde ao do APK compilado. No Linux, testes com GnuPG real e transporte simulado verificaram convites e QR v1/v2/v3, incluindo QR girado e texto encaminhado com quebras. Uma falha de leitura em QR girado foi reproduzida e corrigida com tentativas de rotação após a primeira leitura. A normalização também recebeu teste para texto após convite sem padding. A execução real do Arti no Linux trocou quadros entre dois serviços onion.

O antigo erro genérico ao aceitar o convite da conversa visível com o Linux **não foi reproduzido nem comprovadamente resolvido** nesta revisão. Em teste de host foi reproduzido outro caso de erro genérico: um corpo assinado com JSON truncado. Após correção, o backend classificou como inválidos corpos assinados truncados, com sintaxe inválida, chave duplicada ou UTF-8 inválido em convites v1/v2; isso não estabelece a causa do erro anterior. Sondas isoladas de QR, convites, configurações, conversa, reprodução e gravação passaram no S20 FE. Elas não equivalem à leitura de QR físico ou à inspeção visual do aplicativo principal. Não há medição comparativa do tempo até o primeiro join nesta revisão.

Em `ArtiBackend`, os limites configurados para as respostas de conexão e de aplicação são limites de leitura do socket; `SO_TIMEOUT` não impõe prazo à escrita. Um relógio do destinatário adiantado também pode fazer um convite ainda válido no emissor parecer expirado perto do fim da validade. Esses limites não foram eliminados pela revisão.

As etapas de proteção da entrada, backups, limitação de histórico, concorrência, armazenamento e interface foram implementadas e testadas. Uma atualização baseada no commit `9402990` foi instalada sobre a versão existente no S20 FE com a mesma assinatura. A migração de estado e anexos foi exercitada com dados sintéticos e falha simulada; depois da migração, uma versão antiga do APK não consegue ler os arquivos convertidos. O backup do projeto não contém as chaves nem os dados privados do Android Keystore.

O protocolo v2 de acesso restrito é uma opção experimental e preserva as relações v1 existentes. Sondas isoladas no S20 FE e no Linux trocaram mensagens nas duas direções, simularam perda de recibo e reinício, e verificaram a coexistência de v1 e v2. Clientes sem credencial ou com chave incorreta foram recusados. Os convites dos protótipos Android e Python ainda não foram comprovados como interoperáveis entre si. A credencial do convite permanece autorizada após seu uso; o Arti CLI precisa de um arquivo operacional privado enquanto a utiliza. Veja [as limitações](defesas-onion-arti.md).

As chaves GnuPG novas são criadas protegidas por senha aleatória da relação; as antigas são migradas com um journal cifrado antes de serem usadas. Testes com GnuPG real no Linux cobriram falhas de persistência antes e depois do rename, retomada de aceite v1/v2 e execução simultânea. No S20 FE, sondas isoladas verificaram primária e subchave, rejeição da senha errada e retomada com ambas as ordens de um estado misto e um `.key.tmp` construídos pelo teste. Isso não equivale a uma interrupção física do Android no intervalo exato entre as escritas. Também passaram mensagens v1 e v2 entre Galaxy e Linux, com GnuPG protegido, reinício e perda de recibo.

O S20 FE executa Android 13. StrongBox e o bloqueio da chave em Android 15 ou superior não foram validados em hardware compatível. Depois da migração, versões antigas do APK não conseguem usar as chaves GnuPG protegidas; os backups do projeto não contêm a senha guardada no Android Keystore. A conexão entre dois aparelhos Android, a correspondência dos binários GnuPG ao código-fonte e a distribuição de produção permanecem pendentes.

## Histórico de 2 de dezembro de 2026

A integração Android experimental usa Arti 2.9.0 e foi instalada como versão `0.7.1-experimental` no Galaxy S20 FE de desenvolvimento. Os testes foram pausados a pedido do usuário; não há teste em andamento. Não trate esta versão como auditada ou pronta para distribuição ampla.

## Verificado

- Com uma sonda Android isolada, um contato sintético novo no S20 FE e um perfil Linux descartável trocaram mensagens e respostas nos dois sentidos pela rede Tor real, com GnuPG e confirmação autenticada. A referência de resposta persistiu após reiniciar a sonda.
- No mesmo tipo de ensaio, um áudio sintético foi do Android para o Linux e um vídeo sintético no sentido contrário; o vídeo foi conferido byte a byte após perda intencional de recibo, reinício e reenvio, sem duplicata. Esses testes ocorreram antes da última correção de desvio de relógio.
- Em testes de host com Arti e Tor reais, duas relações onion funcionaram e as verificações cobriram reinício, remoção seletiva, queda do processo, validação de chaves legadas e isolamento SOCKS. A supervisão de processo e a exclusão mútua também foram testadas em sonda separada no S20 FE.
- A validação de pequeno desvio de relógio foi testada com GnuPG real: a chave só é aceita após uma nova inspeção válida; chaves expiradas, revogadas e com data futura excessiva continuam rejeitadas.

## Pendente ao retomar

1. Diagnosticar o erro genérico apresentado pelo aplicativo principal ao aceitar o convite da conversa visível de teste com o Linux. A inserção completa do convite não foi confirmada; truncamento é uma hipótese, não uma causa comprovada. O peer Linux temporário foi encerrado e será necessário criar outro convite de teste.
2. Repetir no S20 FE, com a versão final e dois perfis Linux novos, as mensagens nos dois sentidos para ambos os contatos e após reinício. No ensaio anterior, o primeiro contato passou; o segundo não foi validado por completo. O teste é descrito em [tests/instrumentation/README.md](../tests/instrumentation/README.md).
3. Concluir a verificação Android de recepção no endereço onion legado após atualização de C Tor para Arti: a instalação sobreposta, a preservação do estado sintético e o envio Android → Linux passaram; o retorno foi interrompido antes da confirmação, sem timeout ou falha conclusiva. Em outro ensaio Linux, a continuidade da identidade legada passou pela rede Tor real.
4. Investigar e reduzir a demora de conexão sem prometer tempo fixo: a publicação e os circuitos variaram bastante nos ensaios.
5. Conferir as [pendências de licença do Arti](licencas-arti.md) e a correspondência das fontes do GnuPG antes de distribuição ampla. Os avisos coletados não comprovam, por si só, conformidade completa.

Não é necessário limpar, desinstalar ou ler conversas do aplicativo principal para executar as sondas isoladas. Não se deve substituir a validação bilateral de fingerprints por confirmação automática em conversas reais.
