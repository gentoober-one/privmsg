# Testes de áudio do backend

Em Linux, com Java e GnuPG disponíveis, execute:

```sh
PRIVMSG_AUDIO_STREAM_ONLY=1 ./tests/backend/run.sh
PRIVMSG_VOICE_ONLY=1 ./tests/backend/run.sh
```

O primeiro comando testa leitura de anexos de áudio por blocos nos modos Tor e Nostr simulados, com GnuPG real e dados sintéticos. Ele cobre arquivos enviados e recebidos, leitura antes da entrega no remetente, recusa de recepção parcial, formatos e tamanhos, playlists disfarçadas, corrupção, fragmento ausente, exclusão e reinício. As amostras verificam o contrato de armazenamento; o teste não decodifica MP3 nem demonstra uma conexão de rede real.

`audio_info` consulta um registro concluído e autentica o primeiro fragmento antes de verificar o cabeçalho. Os demais fragmentos são autenticados quando `audio_chunk` os lê. Um fragmento posterior ausente ou corrompido é detectado quando acessado, podendo interromper a reprodução. Não há varredura completa do arquivo antes de iniciar.

O segundo comando verifica a compatibilidade do método anterior `preview_voice` com as gravações WAV do aplicativo, incluindo fila cifrada, recibo perdido e reinício.
