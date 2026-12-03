# Sonda isolada de gravação e reprodução

Compile primeiro o aplicativo pelo `./build.sh` para obter as ferramentas Android
verificadas. Em seguida, execute `./tests/device_voice/build.sh`. A sonda usa a
mesma variável `PRIVMSG_ANDROID_CACHE` do build principal; opcionalmente,
`PRIVMSG_VOICE_PROBE_WORK` altera o diretório de saída, que por padrão é
`build/device-voice-probe`.

No dispositivo de teste, os comandos abaixo instalam apenas um pacote independente,
sem alterar a instalação ou os dados do PRIVMSG. A segunda fase grava cerca de um
segundo pelo microfone e reproduz esse conteúdo brevemente nos dois modos. A amostra
fica em memória e não é escrita em arquivo.

```sh
ADB=adb  # Em WSL, pode ser necessário usar ADB=./tools/adb-windows
"$ADB" install -r build/device-voice-probe/dist/voice-probe.apk
"$ADB" shell pm revoke one.gentoober.voicetest android.permission.RECORD_AUDIO
"$ADB" shell am instrument -w -e mode denied one.gentoober.voicetest/one.gentoober.privmsg.VoiceProbe
"$ADB" shell pm grant one.gentoober.voicetest android.permission.RECORD_AUDIO
"$ADB" shell am instrument -w -e mode microphone one.gentoober.voicetest/one.gentoober.privmsg.VoiceProbe
"$ADB" uninstall one.gentoober.voicetest
```

Cada execução deve informar `INSTRUMENTATION_RESULT: result=PASS` e
`INSTRUMENTATION_CODE: 0`. A primeira verifica a recusa sem permissão; a segunda
verifica captação, parada, cancelamento, limpeza do buffer, formato WAV e reprodução
até o final em 16 kHz e 12 kHz. Estes testes não substituem a entrega real de áudio
entre dois aparelhos.
