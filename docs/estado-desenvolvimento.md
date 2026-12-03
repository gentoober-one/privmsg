# Estado do desenvolvimento — 3 de dezembro de 2026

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
