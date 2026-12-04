# Sonda isolada do leitor QR

A sonda usa o pacote descartável `one.gentoober.qrscantest`. Não usa perfil, contatos, convites ou chaveiros reais. A câmera é acionada, mas os frames são apenas mantidos na memória durante a decodificação e não são gravados nem registrados. O aparelho precisa estar desbloqueado e o teste ocupa a tela.

Compile com `PRIVMSG_ANDROID_CACHE=/caminho/do/cache ./tests/device_qr_scanner/build.sh`, instale o APK de teste indicado, conceda a permissão CAMERA somente a ele e execute:

```sh
adb shell am instrument -w one.gentoober.qrscantest/one.gentoober.privmsg.QrCameraProbe
```

Esse modo confere abertura da câmera, oito ciclos de fechar/reabrir durante a captura, proteção padrão contra prints e decodificação de três QRs sintéticos em memória. Ele não comprova a leitura de um QR físico, nem a aparência da prévia em outros aparelhos ou orientações. O modo `-e mode physical` aguarda até 120 segundos e confere o retorno exato do QR sintético gerado especificamente para a sonda; esse QR não representa um convite utilizável. Após qualquer ensaio, desinstale somente o pacote de teste.
