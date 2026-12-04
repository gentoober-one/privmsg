# Ensaio Nostr no Galaxy com perfis sintéticos

Esta sonda instala o pacote independente `one.gentoober.nostrprobe`, que possui seu próprio UID, Keystore e arquivos. Dois `AndroidBackend` usam diretórios privados separados dentro da sonda, com chaveiros GnuPG e identidades Nostr diferentes. Os dois perfis compartilham o Keystore do pacote de teste; este ensaio não equivale a dois aparelhos. O adaptador Arti é substituído por um stub que recusa Tor, pois o singleton real não permite duas raízes de estado no mesmo processo. GnuPG, Keystore, `AndroidBackend`, helper Nostr e rede do relay são reais. A sonda não abre telas, lê contatos nem acessa o pacote principal.

Na primeira fase, a sonda conecta os dois perfis ao relay real `wss://relay.nostr.net`, troca convite v3, compara as fingerprints sintéticas e confirma bilateralmente. Em seguida, envia texto nos dois sentidos, um WAV sintético normal de A para B e outro grave de B para A; compara os bytes pela prévia e por `audio_info`/`audio_chunk` com `AttachmentAudioSource`, testa o `MediaPlayer` silencioso nos dois perfis e confere recibos autenticados. Não usa o microfone. Um proxy restrito à sonda descarta artificialmente uma resposta depois que ela retorna do relay; o destinatário já persistiu a mensagem e o remetente mantém a fila. O driver encerra somente o pacote de teste, inicia a segunda fase e verifica reenvio, confirmação, deduplicação após reinício e encerramento das relações sintéticas.

O relay pode observar os IPs, horários e identidades Nostr da sonda e pode guardar eventos mesmo após pedido de exclusão. São enviados apenas textos e identidades sintéticos. O teste não comprova remoção no relay, não testa interface e não testa dois dispositivos físicos.

Requer SDK e ferramentas Android já obtidos e verificados, GnuPG ARM64 preparado, Arti e helper Nostr ARM64 de produção prontos, Tor e GPG Linux somente para preparar os binários, JDK 17 e ADB. O build cria um diretório de trabalho novo e uma chave de assinatura temporária; não usa a keystore principal. Ajuste os caminhos do cache e dos binários conforme o ambiente:

```sh
PRIVMSG_ANDROID_CACHE=/caminho/do/cache \
PRIVMSG_NOSTR_DEVICE_WORK=/tmp/privmsg-nostr-device-ensaio \
PRIVMSG_NOSTR_ANDROID_BIN=/caminho/libnostr-transport.so \
PRIVMSG_ARTI_ANDROID_BIN=/caminho/libarti.so \
PRIVMSG_ONION_AUTH_BIN=/caminho/libonion-auth.so \
./tests/nostr_device/build.sh

python3 tests/nostr_device/run.py --adb "$PWD/tools/adb-windows" \
  --serial SERIAL --apk /tmp/privmsg-nostr-device-ensaio/dist/nostr-device-probe.apk \
  --adb-temp /mnt/c/Users/USUARIO/AppData/Local/Temp --execute
```

O driver verifica que o pacote de teste está ausente globalmente antes de instalar, usa uma cópia temporária do APK no diretório indicado, e remove somente o pacote que instalou e a própria cópia. Nunca usa `pm clear`, nem para ou altera o aplicativo principal. Se uma falha impedir a desinstalação, verifique apenas o pacote de teste antes de qualquer limpeza. Os estados sintéticos podem permanecer no aparelho até a remoção desse pacote. Uma versão antiga do pacote de teste é preservada e impede o início.
