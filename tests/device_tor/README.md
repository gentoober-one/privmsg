# Sonda Tor no dispositivo

Sonda separada e sintética para validar `TorBackend` no Android ARM64. O APK usa outro identificador (`one.gentoober.torprobe`), chaveiro e diretório privado próprios; não acessa os dados do aplicativo principal. Ela inicia Tor, aguarda bootstrap, publica um onion v3 e tenta enviar uma mensagem sintética ao próprio serviço através do Tor. Não imprime onion nem mensagem no log. Uma troca consigo mesmo exercita o transporte real, mas não substitui o teste entre dois aparelhos nem verifica OpenPGP.

Após executar o build principal para popular o cache, compile a sonda:

```sh
./tests/device_tor/build.sh
adb -s SERIAL install -r /tmp/privmsg-tor-device-probe/dist/torprobe.apk
adb -s SERIAL shell am start -n one.gentoober.torprobe/one.gentoober.privmsg.TorProbeActivity
adb -s SERIAL logcat -s PrivmsgTorProbe:I '*:S'
```

`BOOTSTRAPPED_AND_ONION_CREATED` indica que Tor concluiu o bootstrap e criou um endereço local; somente `ONION_ROUND_TRIP_OK` confirma a troca pela rede. `ONION_ROUND_TRIP_TIMEOUT` ou `FAILED_...` são falhas. A sonda precisa de rede Tor e pode levar vários minutos; o processo deve permanecer aberto. A remoção do pacote de teste deve ocorrer apenas quando os resultados não forem mais necessários.

O teste de persistência após encerramento abrupto usa a mesma relação sintética em dois processos:

```sh
adb -s SERIAL shell am start -n one.gentoober.torprobe/one.gentoober.privmsg.TorProbeActivity -e mode hold
# Aguarde a sonda registrar IDENTITY_SAVED; então pare somente esta sonda.
adb -s SERIAL shell am force-stop one.gentoober.torprobe
adb -s SERIAL shell am start -n one.gentoober.torprobe/one.gentoober.privmsg.TorProbeActivity -e mode restart
```

Na segunda execução, `IDENTITY_PRESERVED`, `CLOSE_RETURNED` e `DELETE_RETURNED` comprovam, respectivamente, a mesma identidade onion, o retorno do fechamento e a exclusão da relação sintética. O teste registra apenas um hash da identidade no armazenamento privado da sonda e não imprime o endereço. Isso não garante exclusão física.
