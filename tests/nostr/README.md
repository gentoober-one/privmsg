# Testes do transporte Nostr

Os testes usam apenas identidades e quadros sintéticos. Não exponha chaves, pacotes ou conteúdo em logs. Exigem Python 3, Rust com Cargo, JDK 17 e, para o relay simulado, `websockets` 15.0.1 (instale em ambiente Python isolado, se necessário). `run_real_host.sh` e `run_pipe_test.sh` baixam `org.json` em diretório temporário e verificam o SHA-256 fixado antes da compilação Java.

- `cargo test --manifest-path tools/nostr-transport/Cargo.toml --locked`: valida assinatura, destinatário, fragmentos, tamanho, quotas e prazos.
- `cargo build --manifest-path tools/nostr-transport/Cargo.toml --locked` seguido de `python3 tests/nostr/mock_retry.py tools/nostr-transport/target/debug/privmsg-nostr-transport`: relay local recusa as primeiras tentativas, verifica reenvio do mesmo evento e cancelamento. Repita com `PRIVMSG_TEST_REJECT_COUNT=4` para testar esgotamento.
- `tests/nostr/run_pipe_test.sh`: fecha um helper que deliberadamente não lê o pipe cheio e verifica reabertura.
- `tests/nostr/run_real_host.sh`: usa o relay público declarado para testar respostas, cancelamento, reinício do helper e drenagem de callbacks; exige Internet.
- `cargo build --manifest-path tools/nostr-transport/Cargo.toml --locked` seguido de `PRIVMSG_TEST_GPG=1 python3 tests/nostr/real_relay.py tools/nostr-transport/target/debug/privmsg-nostr-transport`: dois processos geram chaves descartáveis e testam frames de 60.000, 500.000 e 1.048.576 bytes e um anexo sintético OpenPGP de 256 KiB. É possível selecionar tamanhos com `PRIVMSG_TEST_SIZES=60000,500000`; `PRIVMSG_TEST_SHUTDOWN=1` também encerra a stream para verificar a saída do processo.

A rede pode demorar ou rejeitar eventos: uma recusa mantém a fila pendente. A confirmação do relay para NIP-09 comprova somente que aceitou a solicitação; não demonstra que apagou cópias.
