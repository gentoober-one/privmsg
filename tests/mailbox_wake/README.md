# Sonda de agendamento da caixa postal

A sonda usa WorkManager real e um backend sintético. Ela verifica que uma falha do trabalho imediato em execução e 24 sinais concorrentes criam um único sucessor, que o sucessor executa e que uma tentativa marcada como periódica mantém o retry. Repete o cenário com um trabalho legado sem token de entrada, como o criado antes da atualização. Confere também que a atualização de um trabalho periódico preserva sua identidade e incrementa sua geração.

A execução compila cópias das classes atuais `MailboxApplication`, `MailboxWorker`, `MailboxWakeGate` e `PushWakeProvider`. Acrescenta à cópia de `MailboxWorker` um gancho para distinguir tentativas periódicas no backend sintético. O gancho não modifica a lógica do agendamento. A sonda não usa GnuPG, relay ou dados reais, nem comprova entrega entre aparelhos ou retomada após morte do processo.

Use um emulador Android 13 ou posterior, com rede disponível e sem o pacote de sonda previamente instalado. São necessários JDK 17, `keytool`, `python3`, SDK e Gradle configurados para o projeto principal. Para usar o cache Gradle offline, defina `PRIVMSG_GRADLE_OFFLINE=1`.

```sh
export ANDROID_HOME=/caminho/para/sdk
export PRIVMSG_GRADLE=/caminho/para/gradle
./tests/mailbox_wake/run.sh "$ANDROID_HOME/platform-tools/adb" emulator-5584
```

O script rejeita aparelhos físicos, cria uma chave de teste temporária e instala apenas `one.gentoober.privmsg.waketest`. Limpa os dados desse pacote de sonda entre os cenários e o remove do emulador ao terminar.
