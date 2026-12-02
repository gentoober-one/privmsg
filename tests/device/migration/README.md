# Migração Android isolada

`tests/device/migration/run.sh` compila dois APKs de diagnóstico, sem instalá-los. A primeira sonda usa o `SecureStore.java` da revisão `300e1ea` (v0.4); a segunda usa o backend e armazenamento atuais. Ambos usam o pacote isolado `one.gentoober.privmsg.migrationprobe`, com backup e rede desativados, e dados inteiramente sintéticos.

Para executar, informe o serial: `tests/device/migration/run.sh SERIAL`. Configure `ADB` se necessário. O roteiro recusa executar quando esse pacote de diagnóstico já existe, instala a versão antiga, grava o estado e atualiza o mesmo pacote sem limpar seus dados. Então verifica que o Android Keystore abre o estado antigo, que seu hash não mudou durante a leitura, e que perfil, relação, fingerprints, IDs, conteúdo e fila continuam disponíveis através do backend novo. Também cria e lê um fragmento sintético criptografado e sincroniza os diretórios reais de estado e spool.

O teste não acessa nem modifica o pacote principal. Não prova que todos os possíveis estados antigos migram, não testa rede Tor e não valida a entrega da mensagem sintética da fila. O pacote de diagnóstico é mantido ao final para inspeção; remova-o somente se desejado antes de repetir o teste. As saídas são identificadores de execução e PASS/FAIL, sem conteúdo do estado.
