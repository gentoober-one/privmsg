# Sonda isolada da tela de convite

Esta sonda compila a `MainActivity` real com um backend substituto em um pacote independente, `one.gentoober.inviteuitest`. Ela não acessa o aplicativo principal, Tor ou chaves reais. Testa o convite sintético incompleto, uma falha assíncrona simulada, a preservação dos dois campos e uma nova tentativa bem-sucedida. Também verifica a opção de convite com acesso restrito e o encaminhamento de convites v1, v2 e v3. Os casos v3 verificam que Tor é o padrão, que escolher Nostr mostra o aviso de privacidade e que aceitar um convite Nostr só chama o backend após confirmação explícita. A validação criptográfica é coberta pelos testes de backend, não pela sonda de interface.

Ela também verifica que o QR é exibido dentro do aplicativo, decodifica o bitmap gerado para convites sintéticos v1 e v2, recusa convites que excedem a capacidade e verifica o metadado sensível da cópia no Android 13 ou superior. A sonda constrói o objeto de cópia sem alterar a área de transferência do usuário. O teste `./tests/invite_qr/run.sh` complementa a sonda com convites assinados pelo GnuPG real em chaveiros descartáveis e transporte Tor simulado.

Para testar a pré-validação sintática dos três prefixos no Linux sem abrir o Android, execute `./tests/device_invite_ui/test_invite_input.sh` com JDK 17 no `PATH`. O teste só verifica a estrutura externa; ele não comprova a autenticidade do convite.

Com o dispositivo desbloqueado e a tela livre, confirme que o pacote de teste não existe em nenhum usuário do aparelho. A primeira saída deve dizer `Unable to find package`; se o pacote já existir, preserve-o e não prossiga:

```sh
./tests/device_invite_ui/build.sh
./tools/adb-windows -s SERIAL shell dumpsys package one.gentoober.inviteuitest
./tools/adb-windows -s SERIAL install /tmp/privmsg-invite-ui-probe/dist/inviteuitest.apk
./tools/adb-windows -s SERIAL shell am instrument -w one.gentoober.inviteuitest/one.gentoober.privmsg.InviteUiProbe
./tools/adb-windows -s SERIAL uninstall one.gentoober.inviteuitest
```

Em 3 de dezembro de 2026, a versão anterior da sonda passou no Galaxy S20 FE para os prefixos v1 e v2, e seu pacote foi removido depois da execução. Os casos v3 precisam de execução no aparelho.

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
