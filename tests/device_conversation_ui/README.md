# Sonda isolada da conversa

Compila a `MainActivity` real com um backend simulado e dados sintéticos no pacote independente `one.gentoober.conversationuitest`. Ela verifica que consultas sem mudança preservam as views e novas mensagens são acrescentadas; remoções, mudanças de estado, entrega e apelido aparecem; respostas são atualizadas quando o original muda ou chega depois; uma solicitação explícita de rolagem funciona sem reconstrução; e a troca de conversa não reutiliza views antigas. Não usa o aplicativo principal, Tor ou chaves reais.

Compile com `./tests/device_conversation_ui/build.sh`. Confirme primeiro que o pacote não existe em nenhum usuário do aparelho; a saída do primeiro comando deve dizer `Unable to find package`. Se já existir, preserve-o e não prossiga. Use a tela desbloqueada e evite executar outra sonda de interface simultaneamente.

```sh
SERIAL=SERIAL_DO_GALAXY
./tools/adb-windows -s "$SERIAL" shell dumpsys package one.gentoober.conversationuitest
cp /tmp/privmsg-conversation-ui-probe/dist/conversationuitest.apk dist/conversationuitest-test-only.apk
./tools/adb-windows -s "$SERIAL" install --no-incremental dist/conversationuitest-test-only.apk
./tools/adb-windows -s "$SERIAL" shell am instrument -w one.gentoober.conversationuitest/one.gentoober.privmsg.ConversationUiProbe
./tools/adb-windows -s "$SERIAL" uninstall one.gentoober.conversationuitest
```

Desinstale somente se a instalação da sonda acima tiver sido concluída por você. O resultado esperado é `result=PASS` e `INSTRUMENTATION_CODE: 0`.
