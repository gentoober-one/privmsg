# Sonda isolada de proteção GnuPG

A sonda usa o pacote independente `one.gentoober.gpgpassprobe` e chaves sintéticas. Ela testa a migração de uma chave primária e sua subchave, senha incorreta após reiniciar o agente e a recuperação de um estado misto com um arquivo `.key.tmp` simulado, nas duas ordens de chave. Não acessa o pacote nem os dados do aplicativo principal.

```sh
sh tests/device/gpg_protection/build.sh
python3 tests/device/gpg_protection/run.py --adb /caminho/para/adb --serial SERIAL --execute
```

O roteiro recusa instalar se o pacote já existir em qualquer usuário do Android. Ele remove somente o pacote que instalou. O estado misto e o arquivo temporário são construídos pela própria sonda; isso não equivale a desligar fisicamente o aparelho no intervalo exato entre as escritas do GnuPG. As mensagens impressas contêm apenas fases e erros genéricos.
