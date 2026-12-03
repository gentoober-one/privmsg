# Estado do desenvolvimento — 2 de dezembro de 2026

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
