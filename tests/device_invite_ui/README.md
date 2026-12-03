# Sonda isolada da tela de convite

Esta sonda compila a `MainActivity` real com um backend substituto em um pacote independente, `one.gentoober.inviteuitest`. Ela não acessa o aplicativo principal, Tor ou chaves reais. Testa o convite sintético incompleto, uma falha assíncrona simulada, a preservação dos dois campos e uma nova tentativa bem-sucedida. Também verifica a opção de convite com acesso restrito e o encaminhamento de convites v1 e v2. A validação criptográfica é coberta pelos testes de backend, não pela sonda de interface.

Ela também verifica que o QR é exibido dentro do aplicativo, decodifica o bitmap gerado para convites sintéticos v1 e v2, recusa convites que excedem a capacidade e verifica o metadado sensível da cópia no Android 13 ou superior. A sonda constrói o objeto de cópia sem alterar a área de transferência do usuário. O teste `./tests/invite_qr/run.sh` complementa a sonda com convites assinados pelo GnuPG real em chaveiros descartáveis e transporte Tor simulado.

Com o dispositivo desbloqueado e a tela livre:

```sh
./tests/device_invite_ui/build.sh
./tools/adb-windows -s SERIAL install -r /tmp/privmsg-invite-ui-probe/dist/inviteuitest.apk
./tools/adb-windows -s SERIAL shell am instrument -w one.gentoober.inviteuitest/one.gentoober.privmsg.InviteUiProbe
./tools/adb-windows -s SERIAL uninstall one.gentoober.inviteuitest
```

Em 3 de dezembro de 2026, a sonda passou no Galaxy S20 FE conectado, inclusive para os dois prefixos, e seu pacote foi removido depois da execução.

## Preferência de captura de tela

O mesmo APK inclui uma sonda que abre as configurações e um QR sintético. Ela verifica o bloqueio inicial, a alternância da proteção nas três janelas, o retorno à tela principal e a persistência após reiniciar o processo. Execute com uma instalação limpa da sonda em um emulador ou aparelho de testes desbloqueado.

```sh
adb -s SERIAL install /tmp/privmsg-invite-ui-probe/dist/inviteuitest.apk
adb -s SERIAL shell am instrument -w -e phase leave_enabled one.gentoober.inviteuitest/one.gentoober.privmsg.ScreenCaptureProbe
adb -s SERIAL shell am force-stop one.gentoober.inviteuitest
adb -s SERIAL shell am instrument -w -e phase persisted one.gentoober.inviteuitest/one.gentoober.privmsg.ScreenCaptureProbe
adb -s SERIAL uninstall one.gentoober.inviteuitest
```

As duas fases devem retornar `result=PASS` e `INSTRUMENTATION_CODE: 0`. A segunda fase restaura o bloqueio.
