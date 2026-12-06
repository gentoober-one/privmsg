# Relay de teste da caixa postal (v1)

Somente para testes, atrás de loopback ou túnel SSH. Recusa escutar fora de loopback.

- NIP-42 obrigatório antes de qualquer REQ ou EVENT.
- Aceita só kind 1059 (um `p`), e kind 5 do próprio destinatário para apagar os seus envelopes.
- REQ só com `kinds:[1059]` e `#p` igual à chave autenticada.
- Retenção: `PRIVMSG_RELAY_RETENTION_SECONDS` (padrão 7 dias) desde o armazenamento, ou a expiração NIP-40, o que vier primeiro.
- Limites: `PRIVMSG_RELAY_MAX_EVENT_BYTES` (96 KiB), `PRIVMSG_RELAY_MAX_PER_RECIPIENT` (1000), `PRIVMSG_RELAY_MAX_PER_PUBLISHER_HOUR` (600), `PRIVMSG_RELAY_MAX_CONNECTIONS` (64).

Teste: `python3 -I tests/mailbox/e2e_mailbox.py <helper> tools/mailbox-relay/relay.py [ws://127.0.0.1:PORTA]`.

## Metadados que o relay ainda observa
Chave pública do destinatário (tag `p`), chave do publicador autenticado (NIP-42), IP de origem (ou da VPS, via túnel), tamanho e horário de recebimento dos envelopes, e quando o destinatário consulta e apaga. Não vê remetente lógico, id da mensagem nem conteúdo (NIP-59 + NIP-44 + OpenPGP).

## Implantação de teste (VPS)
Unit `privmsg-relay-test.service` (neste diretório): usuário de sistema `privmsg-relay` sem shell e sem sudo, só loopback (`IPAddressAllow=localhost`), `ProtectSystem=strict`, `MemoryMax=128M`. Código em `/opt/privmsg-relay` (com `websockets` 15.0.1 puro-Python embutido, SHA-256 do wheel conferido com o PyPI) e dados em `/var/lib/privmsg-relay`.

Acesso: `ssh -N -p 56022 -L 7447:127.0.0.1:7447 root@<vps>`, então `ws://127.0.0.1:7447`.
Parar: `systemctl stop privmsg-relay-test`.
Remover só o relay: `systemctl disable --now privmsg-relay-test && rm /etc/systemd/system/privmsg-relay-test.service && systemctl daemon-reload && rm -rf /opt/privmsg-relay /var/lib/privmsg-relay && userdel privmsg-relay`.
