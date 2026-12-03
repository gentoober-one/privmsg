# Sonda isolada de entrada de convite

A sonda mede no próprio `EditText` (configurado como o da tela de aceitar convite) o comprimento e o SHA-256 do texto inserido por ADB, e compara com o texto que a árvore de acessibilidade mostra. Faz duas medições: uma inserção única e inserção em blocos de 100 caracteres. O texto de 1.573 caracteres é gerado pelo script e usa o mesmo alfabeto de um convite, mas não é um convite válido. Nunca use um convite verdadeiro nesta sonda: o resultado sintético fica no log do Android.

```sh
./tests/device_input/build.sh
./tests/device_input/run.py --serial SERIAL_DO_DISPOSITIVO
```

A execução instala o pacote independente `one.gentoober.inputprobe`, abre a sua tela e a fecha ao terminar. Ela não acessa o pacote principal. Execute somente quando não houver outros testes usando a tela. O campo armazena o texto apenas em memória; o log contém somente comprimento e hash. Uma diferença exclusiva na acessibilidade não prova truncamento do texto no campo. Um resultado positivo demonstra apenas o caminho de entrada ADB testado, não o funcionamento de outras formas de compartilhamento.

Em 3 de dezembro de 2026, no Galaxy S20 FE, a inserção ADB única resultou em 1.122 dos 1.573 caracteres sintéticos no campo e na acessibilidade. A inserção em blocos de 100 preservou os 1.573 caracteres e o SHA-256 tanto no campo como na acessibilidade. A sonda foi removida em seguida. Isso é evidência de que a inserção ADB longa pode falhar nesse aparelho; não estabelece a causa exata de erros anteriores no aplicativo principal.
