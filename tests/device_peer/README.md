# Ensaio sintético entre Galaxy e peer Tor Linux

`run.sh` inicia um processo interativo de dois ou mais perfis de teste usando o mesmo `AndroidBackend`, GnuPG e Tor reais no Linux. Os adaptadores Android Context/Keystore são simulados; o estado do host só existe em memória e o Tor/chaveiro temporário são destruídos ao sair. O canal de stdin/stdout é JSONL e pode conter convites e mensagens sintéticos: mantenha-o privado e não salve sua saída. Cada requisição usa `peer`, `action` e `args`; as ações correspondem ao contrato do backend. `./tests/device_peer/run.sh --self-test` verifica em loopback que a perda é aplicada somente ao ciphertext designado. As ações de ensaio `hold_network`, `release_and_drop` e `drop_status` pausam o envio e descartam especificamente o recibo da mensagem cifrada designada.

`galaxy_test.py --adb /caminho/adb.exe --serial SERIAL` é uma automação experimental que requer o aplicativo atualizado, aparelho desbloqueado e Tor acessível. Ela **não instala nem desinstala pacotes** e aborta se não visualizar a tela de criação de perfil; nunca executa `pm clear` nem modifica perfil existente. Abre o aplicativo, cria um perfil de teste, gera convite e chaves exclusivamente sintéticos, compara automaticamente as duas fingerprints nos dois lados, verifica entrega nas duas direções, simula perda de recibo, força parada somente do app de teste, reinicia, verifica deduplicação e encerra somente a relação que ela própria criou. A ação deixa o perfil vazio criado para o teste. Se ocorrer falha após criar a relação, essa relação sintética pode permanecer no aparelho.

O script não grava nem imprime convite, identificador, fingerprints, dumps de interface ou texto; guarda-os em memória. O comando `adb shell input text` expõe trechos do convite sintético em argumentos de processo por instantes. `uiautomator dump /dev/tty` é consumido em memória somente quando a janela em foco pertence ao aplicativo; nenhuma captura de tela é feita. A automação depende de ADB acessível, árvore de acessibilidade, foco, idioma português e layout compatível; `FLAG_SECURE`, tela bloqueada, teclado ou layout podem impedir a execução. A falha do teste não prova que a privacidade é insegura: inspecione a etapa antes de concluir.

Exemplo:

```sh
python3 tests/device_peer/galaxy_test.py --adb /caminho/para/adb.exe --serial SERIAL
```

Usar exclusivamente identidades e mensagens fictícias; não testar com perfil ou relação reais. Confirmação automatizada vale somente para as fingerprints criadas neste ensaio isolado.

Se um ensaio desta mesma sessão deixou a relação sintética `ParEnsaio` bloqueada e o defeito foi corrigido, o operador que comprovou a origem pode retomar com `resume_after_fix.py`, passando `--adb`, `--serial` e `--confirm-synthetic-relation`. A retomada cancela se houver outra relação, se o alias ou estado divergirem, ou se não conseguir comprovar que o perfil ficou vazio após o encerramento. Ela mantém temporariamente a tela ligada por USB durante a limpeza e o ensaio seguinte, registrando e restaurando o valor anterior em `finally`; se o valor tiver sido alterado externamente, preserva a alteração. A origem da relação não é provada criptograficamente pelo script: a confirmação explícita depende do acompanhamento do operador.

`python3 tests/device_peer/test_resume.py` verifica em host que contatos divergentes ou múltiplos não recebem toques e que a configuração temporária permanece ativa durante o subprocesso.

`visible_demo.py` prepara um peer Linux efêmero e cria no aplicativo já instalado uma relação sintética chamada `Teste Linux`. O script só executa confirmação automática para essa relação criada por ele, compara fingerprints dos dois lados e envia uma mensagem sintética em cada direção. Antes de aceitar, verifica em memória o SHA-256 do convite inserido em blocos de 100 caracteres; aborta caso ele não corresponda. Ele não apaga, bloqueia ou abre outros contatos, nem apaga a relação sintética após o teste. Quando o processo termina, o peer e suas chaves temporárias deixam de existir e a conversa criada no telefone não poderá mais receber mensagens desse peer. Use `--hold-seconds` para manter o peer online por um período após a demonstração; não use essa confirmação automática com contatos reais.

```sh
python3 tests/device_peer/visible_demo.py --adb "$PWD/tools/adb-windows" --serial SERIAL --stay-awake-usb --hold-seconds 300
```
