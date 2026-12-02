# Teste Android isolado do armazenamento

`./tests/device/store/run.sh` compila um APK de diagnóstico sem rede, com pacote próprio. Com um emulador ou aparelho já iniciado e `adb` configurado, execute `./tests/device/store/run.sh SERIAL`. O teste usa somente valores sintéticos; ele não abre nem modifica o armazenamento do aplicativo principal.

O teste escreve um apelido e uma mensagem sintéticos, verifica que não aparecem diretamente no arquivo cifrado e confirma os valores. O processo é encerrado e iniciado outra vez, quando verifica persistência. Também testa recuperação de `.bak` legado, rejeição de uma cifra adulterada, restauração da cifra e remoção lógica, rejeição de estado incompleto `.new` e recusa em substituir a chave Android Keystore perdida silenciosamente. O `logcat` registra somente os nomes das fases, `PASS`/`FAIL` e a classe da exceção, sem valores sintéticos.

O teste não prova eliminação física, proteção do dispositivo comprometido, ausência em todo o sistema, nem que a chave privada OpenPGP tenha proteção por senha. Não deve ser usado em dados reais. Ele cria um pacote de diagnóstico próprio no dispositivo e não o desinstala automaticamente.
