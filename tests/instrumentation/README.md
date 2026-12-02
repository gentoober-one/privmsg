# Sonda isolada sem interface

Esta sonda compila as classes atuais `AndroidBackend`, `OpenPgp`, `GpgEngine`, `SecureStore` e `TorBackend` e as bibliotecas ARM64 em um aplicativo de teste distinto, `one.gentoober.probe`. A instrumentação aponta para **esse próprio pacote**, com UID, chave Keystore, diretórios privados e serviço Tor próprios. Ela não tem `sharedUserId` e não instrumenta, para, limpa, substitui nem desinstala `one.gentoober.privmsg`. A confirmação do pacote separado também é exigida no código antes de abrir o backend.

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

Para testar respostas vinculadas nos dois sentidos e a persistência após reiniciar a sonda, execute:

```sh
python3 tests/instrumentation/galaxy_reply.py --adb "$PWD/tools/adb-windows" --serial SERIAL_DO_APARELHO --execute
```

O roteiro usa apenas mensagens sintéticas, confirma as duas fingerprints, compara os IDs e as referências e remove a sonda ao terminar. Não automatiza a interface visual; o gesto e a rolagem são exercitados pela sonda descrita em `tests/notifications/README.md`.
