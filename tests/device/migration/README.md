# Teste de migração do armazenamento

`tests/device/migration/run.sh` compila duas sondas de diagnóstico; com um serial, instala e depois remove apenas o pacote sintético `one.gentoober.privmsg.migrationprobe`. O roteiro confirma sua ausência global antes da instalação. Não acessa nem altera o aplicativo principal.

A sonda antiga grava estado e fila com o `SecureStore` da revisão `300e1ea` e dois fragmentos no formato PMA1 usando a chave v1. A sonda atual danifica temporariamente um fragmento e verifica que a tentativa de migração falha sem apagar a chave anterior; restaura o fragmento e testa a retomada com PMA1 e PMA2 misturados. Em seguida confirma conteúdo, identificadores, fila, cabeçalhos v2, remoção do alias v1 e reabertura após criar nova instância. A corrupção e todos os dados são sintéticos.

Execute `tests/device/migration/run.sh SERIAL`, configurando `ADB` se necessário. O teste não simula desligamento físico em todas as instruções de I/O, nem prova funcionamento de StrongBox ou comportamento com aparelho bloqueado na API 35; o S20 usado aqui é API 33.

A migração para PMS2/PMA2 é irreversível para um APK antigo após a remoção da chave v1. Voltar apenas o código ou o APK não restaura os dados Android nem o Keystore; o backup do projeto não contém esses dados.
