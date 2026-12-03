# Sonda isolada de notificações Android

A sonda é um aplicativo separado (`one.gentoober.privmsg.notificationprobe`), com UID e backend fictício. Ela não abre o armazenamento, a rede, as identidades ou as conversas do aplicativo real. Verifica que o serviço em primeiro plano inicia e para e que o aviso recebido contém apenas o texto genérico esperado com visibilidade privada. A segunda sonda usa a interface real com dados sintéticos para verificar as cores distintas das mensagens, os controles de anexos, o gesto de resposta pela janela, a rolagem e a solicitação de não aprender o texto digitado no teclado. O teste verifica a opção enviada ao teclado; ela não obriga todos os teclados a respeitá-la. A sonda não comprova entrega por Tor nem o disparo de um aviso após a persistência de uma mensagem real.

Compile com `tests/notifications/build.sh`. Com um aparelho Android conectado e desbloqueado, use o ADB apropriado ao ambiente (neste repositório, `tools/adb-windows` no WSL):

```sh
ADB=tools/adb-windows
"$ADB" install dist/notification-probe-test-only.apk
"$ADB" shell pm grant one.gentoober.privmsg.notificationprobe android.permission.POST_NOTIFICATIONS
"$ADB" shell am instrument -w one.gentoober.privmsg.notificationprobe/one.gentoober.privmsg.NotificationProbe
"$ADB" shell am instrument -w one.gentoober.privmsg.notificationprobe/one.gentoober.privmsg.UiProbe
"$ADB" shell am instrument -w one.gentoober.privmsg.notificationprobe/one.gentoober.privmsg.PrivacyUiProbe
"$ADB" uninstall one.gentoober.privmsg.notificationprobe
```

Os resultados esperados começam com `PASS` nas três sondas. A concessão de `POST_NOTIFICATIONS` aplica-se apenas ao pacote da sonda; em Android anterior à versão 13, a permissão não existe e a linha `pm grant` deve ser omitida. Execute o teste somente se o pacote de sonda não estiver previamente instalado.
