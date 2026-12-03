# Sonda isolada da conversa

Compila a `MainActivity` real com um backend simulado e dados sintéticos no pacote independente `one.gentoober.conversationuitest`. Ela verifica que consultas sem mudança preservam as views e novas mensagens são acrescentadas; remoções, mudanças de estado, entrega e apelido aparecem; respostas são atualizadas quando o original muda ou chega depois; uma solicitação explícita de rolagem funciona sem reconstrução; e a troca de conversa não reutiliza views antigas. Não usa o aplicativo principal, Tor ou chaves reais.

Compile com `./tests/device_conversation_ui/build.sh`. Confirme primeiro que o pacote não existe em nenhum usuário do aparelho; a saída do primeiro comando deve dizer `Unable to find package`. Se já existir, preserve-o e não prossiga. Use a tela desbloqueada e evite executar outra sonda de interface simultaneamente.

```sh
SERIAL=SERIAL_DO_GALAXY
./tools/adb-windows -s "$SERIAL" shell dumpsys package one.gentoober.conversationuitest
cp /tmp/privmsg-conversation-ui-probe/dist/conversationuitest.apk dist/conversationuitest-test-only.apk
./tools/adb-windows -s "$SERIAL" install --no-incremental dist/conversationuitest-test-only.apk
./tools/adb-windows -s "$SERIAL" shell am instrument -w one.gentoober.conversationuitest/one.gentoober.privmsg.ConversationUiProbe
./tools/adb-windows -s "$SERIAL" shell am instrument -w one.gentoober.conversationuitest/one.gentoober.privmsg.InsetsUiProbe
./tools/adb-windows -s "$SERIAL" shell am instrument -w -e orientation landscape one.gentoober.conversationuitest/one.gentoober.privmsg.InsetsUiProbe
./tools/adb-windows -s "$SERIAL" uninstall one.gentoober.conversationuitest
```

Desinstale somente se a instalação da sonda acima tiver sido concluída por você. O resultado esperado é `result=PASS` e `INSTRUMENTATION_CODE: 0`.

`InsetsUiProbe` verifica os limites reais do campo da conversa e do cabeçalho de configurações. Quando o teclado abre, também verifica o campo com ele visível. No Android 15 ou superior, injeta insets de barras, recorte e teclado para conferir a aplicação e a remoção das margens, inclusive uma navegação lateral de paisagem. O resultado identifica quando a verificação específica de API 35 ou o teclado foram ignorados. Em um aparelho ou emulador que não permite mudar a orientação, a execução solicitando paisagem informa falha.
