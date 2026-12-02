# Referência de interoperabilidade Android → iOS, versão de trabalho 1

Este documento descreve o código Android inspecionado, não uma implementação
iOS nem uma especificação de segurança independente. Em caso de divergência,
verificar o código e os testes correspondentes antes de alterar o protocolo.
Não foram executados testes iOS nem comprovada interoperabilidade iOS/Android.

Referências de conteúdo do Android inspecionado (SHA-256):

```
AndroidBackend.java  2d632c49c8d7e24599458b9b22c726e73fe7e1729ce55aff3a743cc06a94b475
OpenPgp.java         5f0e2d3e91266f09fefccd34ae6505c66560e38d81f83bb16fc84ce88fde0898
TorBackend.java      4b9b97e4c3941cbb24b82564b0dac70cac3a77dc2c3e2ab81fee584997ac364b
```

## Rede

O cliente conecta apenas ao SOCKS do Tor em `127.0.0.1`, usa SOCKS5 sem
autenticação e envia o nome onion como domínio (`ATYP=3`) à porta virtual 80.
Não resolve o destino localmente e não tenta conexão direta. O Android exige
nome `[a-z2-7]{55}d.onion`. Cada conexão carrega um pedido e uma resposta:
um inteiro de 4 bytes em ordem de rede seguido por 1 a 262.144 bytes. O
servidor escuta somente no loopback, aceita no máximo oito conexões ativas e
usa limite de 20 segundos. Os quadros são JSON UTF-8; não são autenticados por
si só. Os dados sensíveis ficam no conteúdo OpenPGP cifrado e assinado.

## Convite

O convite começa com `privmsg1:` e contém JSON codificado em Base64 URL-safe.
Esse objeto contém `public_key` e `signed`, também codificados em Base64
URL-safe. `signed` é um objeto OpenPGP assinado que envolve um JSON com `v=1`,
`conversation`, `onion`, `fingerprint`, `token` e `expires` (segundos Unix).
IDs de conversa e token são valores aleatórios de 32 bytes em hexadecimal
minúsculo. A chave pública deve ser importada em chaveiro isolado e a
assinatura verificada antes de aceitar o convite. A fingerprint assinada deve
corresponder à chave importada. Validade: 24 horas, com tolerância de 300 s
na verificação do futuro. O lado que criou aceita até oito tentativas antes de
usar o convite. O uso é único, admitindo reenvio idêntico já aceito.

O convite inicial autentica a associação onion/chave em relação à própria
chave, mas não substitui comparação independente das fingerprints. As duas
pessoas devem confirmar antes de mensagens de texto serem liberadas.

## Envelopes

O objeto cifrado e assinado contém `v=1`, `conversation`, `sender`,
`recipient`, `type` e `id`. As fingerprints são da chave primária, em
hexadecimal maiúsculo; `id` é aleatório de 32 bytes em hexadecimal minúsculo.
Assinatura, integridade, fingerprint primária do signatário, destinatário,
contexto, versão e tipo precisam ser validados antes de utilizar o conteúdo.
Rejeitar chaves expiradas ou revogadas, assinatura ausente ou de terceiro,
JSON malformado, nomes duplicados e dados fora dos limites. Subchaves válidas
devem ser associadas à fingerprint primária esperada. A implementação Android
limita a chave pública a 65.536 bytes, o envelope em claro a 16.384 e o
OpenPGP cifrado a 131.072.

O pacote de entrada `join` contém `kind`, `public_key` e `payload`; o
envelope inclui `token` e o `onion` de quem aceitou. A resposta tem `payload`
com envelope `joined` e `reference` apontando para o ID original. Mensagens
posteriores usam `kind=message` e `payload`. O envelope `confirm` recebe
`confirm_ack`, com `reference` e o booleano `confirmed`. O envelope `text`
contém `text`, `created` e `expires`. Seu retorno `ack` aponta por `reference`
para o ID original. Cada `payload` é OpenPGP cifrado e assinado, codificado em
Base64 URL-safe. Serialização JSON não exige ordem fixa de campos, mas os
bytes assinados precisam ser preservados durante a verificação.

Texto em UTF-8 tem limite de 12.000 bytes. A fila expira após sete dias e o
registro de deduplicação dura nove dias. O destinatário persiste mensagem e
ID antes de gerar o recibo; ao reenviar o mesmo ID após perda do recibo ou
reinício, não deve adicionar uma segunda cópia. O remetente só considera
entregue após autenticar o recibo e conferir a referência.

## Verificações mínimas para o port

- Testar convite alterado, vencido e reutilizado; troca de chave; confirmação
  bilateral e impossibilidade de envio antes dela.
- Testar assinaturas ausentes, de terceiros, expiradas e revogadas, subchaves,
  mensagens corrompidas e mensagens repetidas de outra conversa.
- Testar perda do recibo, retransmissão e deduplicação após reinício, Tor fora
  do ar, proteção de arquivos e exclusão de uma relação.
- Com Tor real, medir o tráfego e verificar ausência de resolução local do
  nome onion e de conexões diretas aos contatos.
- Validar tudo nas duas direções entre um iPhone e um Android reais. Manter o
  app aberto durante o teste; o iOS pode suspender processos em segundo plano.
