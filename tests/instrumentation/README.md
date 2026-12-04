# Sonda isolada sem interface

Esta sonda compila as classes atuais `AndroidBackend`, `OpenPgp`, `GpgEngine`, `SecureStore` e `ArtiBackend` (e inclui `TorBackend` para testes de compatibilidade) e as bibliotecas ARM64 em um aplicativo de teste distinto, `one.gentoober.probe`. A instrumentação aponta para **esse próprio pacote**, com UID, chave Keystore, diretórios privados e serviço Tor próprios. Ela não tem `sharedUserId` e não instrumenta, para, limpa, substitui nem desinstala `one.gentoober.privmsg`. A confirmação do pacote separado também é exigida no código antes de abrir o backend.

O teste exige ADB no Windows, wrapper `tools/adb-windows`, PowerShell e um peer Linux descartável iniciado por `tests/device_peer/run.sh`. Ele valida convite sintético, comparação de fingerprints completas, confirmação bilateral, duas mensagens e respectivos recibos autenticados através de dois serviços onion reais. O socket de controle existe apenas durante o teste, é local e tem nome e autenticação aleatórios. Somente dados sintéticos são usados; convites, fingerprints e textos transitam em memória e não são impressos. O token e os dados sintéticos passam brevemente por argumentos de processos ADB/PowerShell.

O roteiro de texto não testa a interface do aplicativo instalado, nem deduplicação após reinício ou recibo perdido. Por ter outro UID e pacote, não comprova que o estado existente do app principal seja utilizável; serve como segunda evidência do mesmo código no aparelho quando a tela estiver bloqueada.

Apenas depois de confirmar o aparelho e encerrar testes concorrentes, compile e execute explicitamente:

```sh
./tests/instrumentation/build.sh
python3 tests/instrumentation/galaxy_e2e.py --adb "$PWD/tools/adb-windows" --serial SERIAL_DO_APARELHO --execute
```

O driver recusa instalar se não conseguir confirmar ausência global do pacote de sonda. Não utiliza `-r` na instalação; remove ao final somente a sonda que acabou de instalar. O processo do Tor e chaveiros do peer Linux ficam em diretório temporário e são descartados pelo próprio harness. Se uma falha impedir a limpeza, verifique o pacote de sonda antes de agir; nunca remova o app principal ou os dados de outros usuários Android. A execução exige conexão à rede Tor, e pode demorar vários minutos.

Para testar também anexos sintéticos em blocos nas duas direções, com confirmação perdida e reinício da sonda Android, execute após a compilação:

```sh
python3 tests/instrumentation/galaxy_attachments.py --adb "$PWD/tools/adb-windows" --serial SERIAL_DO_APARELHO --execute
```

O provedor Android, privado à sonda, gera bytes sintéticos e verifica a saída em memória. O peer Linux usa somente uma pasta temporária privada para dados sintéticos. As amostras têm os tipos `audio/ogg` e `video/mp4`, mas seus bytes são aleatórios: o ensaio verifica transporte e integridade, não a reprodução de mídia. O reinício e a eventual remoção afetam apenas o pacote de teste.

Para testar as mensagens de voz WAV do aplicativo nos dois sentidos, com opções normal e grave, use:

```sh
python3 tests/instrumentation/galaxy_voice.py --adb "$PWD/tools/adb-windows" --serial SERIAL_DO_APARELHO --execute
```

O ensaio gera amostras sintéticas, chama `send_voice` no Android e verifica os bytes recebidos pelo Linux. Para o sentido inverso envia WAV pelo peer Linux e compara, dentro da sonda Android, os bytes retornados por `preview_voice`. A sonda não usa o microfone, não abre a interface nem opera o pacote principal. Os arquivos temporários no Linux contêm apenas amostras sintéticas. O driver se conecta diretamente ao encaminhamento ADB em `127.0.0.1`, que deve estar acessível no host; ele não usa PowerShell. Se o ADB Windows não conseguir ler o APK no filesystem do WSL, copie o APK de teste para um caminho temporário no C: e informe-o com `--apk`.

Para assinar a sonda com uma chave de teste separada, defina `PRIVMSG_INSTRUMENT_KEYSTORE` para um keystore que tenha o alias `privmsg-debug` e senha de teste `android`; a chave do aplicativo principal não é necessária.

Para testar respostas vinculadas nos dois sentidos e a persistência após reiniciar a sonda, execute:

```sh
python3 tests/instrumentation/galaxy_reply.py --adb "$PWD/tools/adb-windows" --serial SERIAL_DO_APARELHO --execute
```

O roteiro usa apenas mensagens sintéticas, confirma as duas fingerprints, compara os IDs e as referências e remove a sonda ao terminar. Não automatiza a interface visual; o gesto e a rolagem são exercitados pela sonda descrita em `tests/notifications/README.md`.

## Atualização de uma relação C Tor para Arti

`galaxy_upgrade_arti.py` instala uma sonda antiga com a cópia de `AndroidBackend` da v0.6, cria uma relação sintética com um par Linux por Tor real e troca uma mensagem. Em seguida, encerra somente a sonda e instala por cima uma sonda com o backend Arti, sem limpar dados; verifica contato, fingerprints e histórico e tenta mensagens nos dois sentidos usando a mesma relação. A entrega Linux → Android é a evidência de que o onion anunciado antes da atualização continua utilizável.

O teste requer os dois APKs de sonda assinados pela mesma chave de teste. Compile-os sequencialmente, fora de outros builds que alterem `dist/instrumentation-test-only.apk`:

```sh
PRIVMSG_INSTRUMENT_BACKEND_SOURCE="$PWD/tests/instrumentation/fixtures/AndroidBackend-v0.6.java.txt" ./tests/instrumentation/build.sh
cp dist/instrumentation-test-only.apk dist/instrumentation-legacy-test-only.apk
./tests/instrumentation/build.sh
cp dist/instrumentation-test-only.apk dist/instrumentation-arti-test-only.apk
python3 tests/instrumentation/galaxy_upgrade_arti.py --adb "$PWD/tools/adb-windows" --serial SERIAL_DO_APARELHO --execute
```

Informe `PRIVMSG_ARTI_ANDROID_BIN` durante os builds se o binário ARM64 estiver fora do local padrão; o supervisor também deve estar compilado. O roteiro confirma que `one.gentoober.probe` estava ausente antes de instalar e remove somente esse pacote, nunca o aplicativo principal. Todo conteúdo e todas as identidades do ensaio são sintéticos.

Em uma execução no Galaxy S20 FE, a troca inicial com C Tor, a instalação sobreposta, a preservação dos dados sintéticos e o envio Arti Android → Linux passaram. A etapa Linux → Android ao onion antigo permaneceu sem confirmação até o ensaio ser interrompido a pedido para liberar o aparelho; não houve erro explícito nem timeout; portanto, **essa execução não comprovou o recebimento no endereço legado após a atualização**. Uma consulta independente ao onion também foi interrompida sem resultado. A sonda foi removida e os processos de teste foram encerrados.

Para verificar dois contatos simultâneos com Arti no Android e dois perfis C Tor Linux descartáveis, compile a sonda atual e execute:

```sh
python3 tests/instrumentation/galaxy_multi_arti.py --adb "$PWD/tools/adb-windows" --serial SERIAL_DO_APARELHO --execute
```

O teste cria dois convites novos, confirma as fingerprints de cada relação e verifica por booleano na sonda que os onions ativos são distintos. Troca mensagens e recibos autenticados nos dois sentidos com cada contato, confere a separação dos históricos e repete após reiniciar a sonda. Os contatos e mensagens são sintéticos; o script preserva o pacote principal e remove somente o aplicativo de instrumentação que instalou.

Em uma execução no S20 FE, o primeiro contato trocou mensagens nos dois sentidos, mas o segundo convite foi recusado pelo GnuPG do peer Linux, que considerou inválida a chave recém-criada. O relógio Android estava cerca de quatro segundos adiantado; um teste GnuPG separado reproduziu validade `i` para chave sintética com data futura. A sonda passou a esperar o relógio do peer alcançar o timestamp antes de aceitar o convite, sem relaxar a validação. A repetição foi interrompida antes de verificar o segundo contato para liberar o aparelho; portanto essa hipótese e a conversa completa com dois contatos continuam sem confirmação final.

## Autorização de cliente v2 e convivência com v1

`galaxy_auth_v2.py` compila e instala somente o pacote isolado da sonda. O ensaio estabelece uma relação por convite v2 Android → Linux e outra Linux → Android, confirma as duas fingerprints, transmite mensagens e verifica os recibos. Um terceiro processo C Tor, iniciado em tmpfs com perfis sintéticos, tenta acessar o onion sem credencial e com uma chave errada. O ensaio perde deliberadamente um recibo, reinicia somente a sonda e confirma reenvio sem duplicata; também cria um contato v1 simultâneo e volta a enviar pela primeira relação v2. Não imprime convites, credenciais, mensagens nem onions.

Exige C Tor no Linux, Python com `cryptography`, ADB e um Arti ARM64 compilado com `restricted-discovery`, além do helper ARM64 correspondente. Por exemplo:

```sh
PRIVMSG_ARTI_ANDROID_BIN=/caminho/para/arti-arm64 \
PRIVMSG_ONION_AUTH_BIN=/caminho/para/helper-arm64 \
./tests/instrumentation/build.sh
python3 tests/instrumentation/galaxy_auth_v2.py --adb "$PWD/tools/adb-windows" --serial SERIAL_DO_APARELHO --execute
```

Em 3 de dezembro de 2026, o ensaio completo passou no Galaxy S20 FE com Arti 2.9 e GnuPG nativos, em comunicação com C Tor real no Linux. A sonda e suas relações sintéticas foram removidas. Esse resultado não comprova resistência a um convite vazado nem revogação imediata da credencial Tor; não mede correlação de tráfego ou proteção contra dispositivo comprometido. A sonda de interface separada `tests/device_invite_ui` verificou a opção experimental e o reconhecimento dos prefixos v1/v2.

## Edições entre Android e Linux

Com a sonda atual compilada, `python3 tests/instrumentation/galaxy_edit.py --adb "$PWD/tools/adb-windows" --serial SERIAL_DO_APARELHO --execute` usa uma relação Tor v1 e identidades sintéticas em um pacote Android isolado e um peer Linux descartável. Verifica mensagem original, edição assinada, manutenção do ID, marcador e recibo autenticado nos dois sentidos, além de persistência no Android após reiniciar somente a sonda. O roteiro encerra a relação sintética e remove somente o pacote de teste que instalou; não acessa o aplicativo principal. Essa prova não equivale a uma conversa entre dois aplicativos Android reais nem verifica versões antigas.
