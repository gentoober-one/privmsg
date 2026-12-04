# Resultados locais

## Bateria automatizada no computador — 4 de dezembro de 2026

Nesta execução não foram usados aparelhos físicos. Passaram a suíte integral de backend, OpenPGP, recebimento, convites e QR, endereços onion, filas, edição, recibos, áudio e anexos, além dos testes de assinatura com chaves descartáveis e das sondas de migração e autorização Tor no Linux. Os testes de áudio incluíram formatos gerados pelo FFmpeg e casos com GnuPG real; alguns usam transportes simulados.

O ensaio `backend_tor` com Tor e GnuPG reais passou, mas o reenvio após reinício levou 456 segundos e houve timeouts temporários. O transporte Nostr passou nos testes simulados e no relay real com quadros sintéticos e carga OpenPGP; uma solicitação de exclusão aceita pelo relay não comprova a eliminação de cópias. O teste de encerramento de Tor exigiu JDK 25 nesta máquina, pois a dependência usa bytecode incompatível com o JDK 17.

Os scripts `backend_tor`, `device_end_unit` e `nostr/run_backend_attachments` falharam inicialmente ao compilar por omitirem `InviteInput.java`; após corrigir somente as listas de fontes, os três passaram. Os logs locais estão em `/tmp/privmsg-host-20261204/`. A [bateria manual em dois Androids](ROTEIRO-TESTE-DOIS-ANDROIDS.md) permanece **pendente de teste físico**; esta execução não comprova que a falha de áudio relatada esteja resolvida.

## Balões de áudio — versão 0.7.9-experimental

Em sonda isolada no S20 FE, áudios enviados e recebidos foram apresentados com reprodução e pausa no próprio balão. Foram exercitados WAV, M4A e Ogg, retomada, troca de áudio, término e menu por toque prolongado. Para gravações PCM16 WAV do aplicativo, a forma de onda é calculada a partir das amostras em memória, sem arquivo temporário em texto claro; formatos não analisados mostram uma linha neutra. Os testes de host verificaram cálculo dos picos e duração, leitura por blocos, limites e limpeza de buffers.

## Vistos de entrega e leitura

Uma sonda isolada no S20 FE verificou balões próprios sem o rótulo “Você”, indicadores de entrega e leitura, visibilidade na conversa, pausa, foco, revisão editada e reenvio após expiração. Os testes de backend usaram GnuPG real e transportes simulados para autenticação, deduplicação, perda de ACK, reinício, fila cheia, cliente antigo e revisão. Uma sonda no S20 e um peer Linux trocaram recibos nos dois sentidos por Tor real; outra sonda usou dois perfis sintéticos no S20 e relay Nostr real, inclusive para leitura de uma revisão editada. Os pacotes de teste foram removidos. A marca de leitura indica exibição na área visível do aplicativo, não prova de leitura humana.

## Balões, edição e entrega de áudio

No S20 FE, uma sonda de interface isolada verificou balões mais compactos, toque prolongado para ações, deslizar para responder, edição de texto próprio, estado de edição e espera apresentada apenas após três segundos em operação lenta. O teste de cópia verificou a opção, sem alterar a área de transferência real. Os testes de backend da edição usaram GnuPG real e transportes simulados, inclusive concorrência, perda de recibo, reinício, conteúdo de terceiro ou outra conversa, expiração offline e destinatário antigo. A edição também foi trocada nos dois sentidos entre sonda Android e Linux por Tor real, e entre dois perfis isolados no S20 por relay Nostr real.

Após relato de áudio preso em espera, uma sonda no S20 enviou áudio sintético curto e outro de 384.044 bytes por relay Nostr real, verificando recepção, reprodução, bytes e ACK. Outro ensaio com dois perfis Linux e relay real entregou WAV sintético de 320.044 bytes em cerca de dez segundos. A falha específica da conversa real não foi reproduzida: esses testes não comprovam entrega entre os dois aparelhos do usuário. O estado de anexo pendente agora exibe o número de partes confirmadas, quando disponível, sem atribuir uma causa à espera.

## Revisão local de 3 de dezembro de 2026

O build Android arm64 concluiu e a assinatura do APK foi verificada. No S20 FE, sondas isoladas passaram para câmera e QR sintético, convite, configurações, conversa, reprodução e gravação de áudio; os pacotes de sonda foram removidos. Não foram verificadas a leitura de QR físico nem a aparência visual das telas. No host, passaram os testes de QR com convites GnuPG v1/v2/v3 e quatro orientações, `invite_qr`, `onion_address`, `arti_pool`, `backend_receive`, `attachment_audio`, `audio_formats`, `socket_failure`, os testes Java de SOCKS e a falha de fechamento ao exportar anexo. Os testes de transporte de convite usam rede simulada.

Após a correção em OpenPGP, a suíte integral `tests/backend/run.sh` passou com GnuPG real e transportes simulados, assim como os testes de OpenPGP, QR e `backend_receive` repetidos. Incluiu mensagens, anexos, áudio, Nostr simulado, fila, contatos, recuperação, erros de convite e migração de apelidos.

O teste integral `arti_backend_host` passou com Arti 2.9.0, incluindo dois serviços onion reais, quadros nos dois sentidos, reinício e remoção seletiva. Uma primeira execução com outro binário Arti terminou em `java.io.IOException: Identidade inválida` em `ArtiBackend.validateLegacy`; a causa específica não foi estabelecida e o ensaio passou com o outro binário. Isso não equivale ao teste completo de convites e mensagens entre o Galaxy e outro dispositivo.

Um teste isolado com GnuPG real simulou desvio de relógio alterando o vencimento assinado de convites v1/v2: diferenças de 20 minutos nos dois sentidos foram aceitas e uma validade duas horas além do limite foi recusada. O relógio do sistema e o do aparelho não foram alterados; o transporte do teste é simulado e a entrega pela rede real não foi verificada nesse cenário.

Uma sonda Android isolada no S20 FE e um peer Linux descartável concluíram o fluxo Tor v1 pela rede real: convite, comparação e confirmação de fingerprints sintéticas, mensagens nos dois sentidos e recibos autenticados. A relação da sonda foi encerrada ao final. Essa prova usa a implementação de backend atual em um pacote de teste e não comprova o fluxo visual no aplicativo principal.

Com outra sonda isolada, o fluxo Tor v2 de acesso restrito também passou em rede real entre S20 FE e Linux: convites e confirmação das fingerprints, mensagens nos dois sentidos, recusa de clientes sem credencial ou com credencial incorreta, recibo perdido, reinício, deduplicação e coexistência com v1. As relações sintéticas foram encerradas após o ensaio.

Uma sonda Nostr com dois perfis sintéticos no mesmo S20 FE e relay real passou por convite, confirmação bilateral, texto e recibos nos dois sentidos, reprodução de áudio normal e grave, perda de recibo, reinício, reenvio e deduplicação. A sonda foi removida. O teste não comprova comunicação entre dois dispositivos, nem comprova que o relay tenha excluído eventos ou cópias.

Medição pontual com `python3 tests/measure_identity.py`, Linux x86_64, Python 3.14.4, GnuPG 2.4.8 e Tor 0.4.9.11: geração de uma chave sintética e subchave levou 0,072 s e criou 53.070 bytes em arquivos regulares do chaveiro. Um processo Tor dedicado levou 0,114 s até gerar o endereço local, com 223 bytes em arquivos do diretório onion e 465 bytes no estado Tor inicial. Isso não inclui bootstrap, publicação, uso de CPU/memória em regime, cache posterior ou armazenamento da conversa; não é previsão de desempenho. O desenho atual inicia um Tor por relação, de modo que processos, conexões de rede e publicação de descritores também crescem com as relações. Essas parcelas ainda precisam de medição sob carga.

`python3 tests/onion_real.py` inclui um teste que trocou mensagens GnuPG e recibos autenticados em ambas as direções por dois serviços onion reais, inclusive após perda de recibo e reinício do receptor. Nesse teste, a confiança é configurada diretamente: o fluxo de convite e a verificação bilateral não foram testados de ponta a ponta. Também verificou falha após desligar o Tor de origem. O teste básico passou em uma execução anterior; na execução combinada mais recente o cenário integrado passou, mas o teste básico seguinte foi interrompido enquanto aguardava conexão. Os dois testes não foram observados concluindo juntos nessa execução. Um teste separado simula o proxy e verifica que a aplicação envia o nome onion pelo SOCKS, bloqueia `getaddrinfo` e rejeita destinos não onion. Esses testes não demonstram ausência de qualquer vazamento em todo o sistema operacional nem auditam o comportamento interno do Tor.

A inspeção automatizada de disco procura marcadores sintéticos nos arquivos cifrados de estado após recebimento, reinício e exclusão. Isso não é auditoria de todos os arquivos, journaling, memória, swap ou backups; a chave privada sem senha está disponível no próprio perfil e pode ser usada para decifrar o estado. Os testes criam chaveiros e serviços temporários, sem usar a identidade pessoal.

A suíte local cobre rejeição de assinatura ausente ou de terceiro, integridade e contexto, convite alterado ou repetido, expiração, deduplicação após reinício, perda de recibo e concorrência de sessões no mesmo processo. A trava não cobre vários processos nem todas as alterações diretas ao armazenamento. Ainda não há teste completo de substituição de chave, bloqueio, recuperação ou interface.
