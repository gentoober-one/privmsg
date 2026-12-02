# Sonda Android: dois serviços onion

A sonda é um aplicativo Android de teste, com pacote próprio `one.gentoober.multitorprobe` e dados sintéticos. Ela usa a implementação `TorBackend` do projeto e o Tor embarcado, sem abrir o perfil ou as chaves do aplicativo principal. A compilação exige o cache preparado pelo `build.sh` do projeto:

```sh
./tests/device_tor_multi/build.sh
# Use o caminho do APK impresso pelo comando; instale apenas no dispositivo de teste.
tools/adb-windows -s SERIAL install /tmp/privmsg-multitor-device-probe/dist/multitorprobe.apk
tools/adb-windows -s SERIAL shell am start -n one.gentoober.multitorprobe/one.gentoober.privmsg.MultiTorProbeActivity
tools/adb-windows -s SERIAL logcat -d -s PrivmsgMultiTorProbe:I '*:S'
# Ao terminar, remova exclusivamente o pacote de teste e seus dados sintéticos.
tools/adb-windows -s SERIAL uninstall one.gentoober.multitorprobe
```

A sonda inicia duas relações, verifica que os dois onions são distintos, consulta `GETCONF HiddenServiceOptions`, monitora a publicação do segundo descritor por eventos `HS_DESC` e tenta trocar quadros sintéticos pelos dois onions. Depois fecha o segundo e confirma que o primeiro ainda responde. `PASS` indica que todos esses passos foram concluídos; o teste tem até quatro minutos de tentativas para cada ida e volta e pode falhar ou demorar conforme as condições da rede. Os logs não imprimem endereços onion ou conteúdo de usuários. Esta sonda não testa o fluxo completo do aplicativo, criptografia das mensagens, notificações ou comunicação entre dois dispositivos.

## Observação no Galaxy S20 FE

Em 2 de dezembro de 2026, a primeira execução inicializou o Tor em 18.698 ms e o segundo serviço em 264 ms; o primeiro onion respondeu em 14.823 ms após iniciar o segundo, mas o segundo não respondeu dentro de quatro minutos. Na segunda execução, a inicialização levou 18.507 ms e a criação do segundo serviço 407 ms. A configuração consultada continha os dois serviços, o segundo descritor teve eventos `UPLOADED`, e o primeiro onion respondeu em 177.005 ms, seguido pelo segundo em 6.477 ms. Após fechar o segundo, o primeiro respondeu em 2.517 ms e a sonda terminou com `PASS`. Outra sonda Tor estava ativa em paralelo durante a segunda execução.

Os números são observações pontuais, sem garantia de tempo de conexão. A criação rápida do serviço não significa que ele já esteja acessível: publicação, circuitos e condições da rede podem introduzir atrasos relevantes. O pacote da sonda foi removido depois da execução.
