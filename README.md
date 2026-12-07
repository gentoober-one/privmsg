# Privmsg — experimental

<img src="assets/privmsg-icon.png" alt="Ícone do Privmsg" width="128">

Converse individualmente e compartilhe arquivos com mensagens OpenPGP assinadas e cifradas. Escolha serviços onion do Tor ou o relay Nostr ao criar uma conversa. O aplicativo não pede telefone, e-mail, nome civil ou cadastro. Cada relação tem suas próprias chaves; as relações Tor também usam endereços onion distintos. Este é um projeto separado, inspirado no [encmsg](https://github.com/gentoober-one/encmsg).

## Instalação para desenvolvimento

O APK é destinado a Android 10 ou superior em aparelhos **arm64-v8a**. Para compilá-lo em Linux x86-64, instale Java, `keytool`, `curl`, `unzip`, `zip`, `sha256sum`, `dpkg-deb`, `patchelf`, Python 3.11 ou superior, um compilador Rust/Cargo com o alvo `aarch64-linux-android` e um Android NDK para Linux. Instale também `adb` para usar USB. O Arti 2.9.0 é compilado a partir do pacote oficial fixado por hash e seu `Cargo.lock`; a compilação usa diretórios próprios e não altera o SDK global nem o chaveiro GnuPG pessoal:

```sh
PRIVMSG_ANDROID_NDK=/caminho/para/android-ndk ./build.sh
adb install dist/privmsg-android-experimental.apk
```

A compilação inclui o helper X25519 de `tools/onion-auth`, com dependências fixadas em `Cargo.lock`. Para reutilizar um helper ARM64 já compilado durante testes, informe `PRIVMSG_ONION_AUTH_BIN=/caminho/para/helper` junto das variáveis do build. A autorização de cliente v2 permanece experimental; veja [suas limitações](docs/defesas-onion-arti.md).

O APK gerado é assinado com uma chave local de **depuração**, criada em `build/debug.keystore`. Guarde essa chave em local privado se precisar atualizar sua própria instalação: um APK assinado por outra chave não atualiza o aplicativo instalado. Se a chave padrão estiver ausente, uma nova será criada e o APK resultante não atualizará a instalação assinada pela chave anterior. Essa assinatura serve para desenvolvimento; não estabelece a identidade de um publicador e não é apropriada para uma publicação de produção. Para atualizar uma instalação de desenvolvimento existente, é possível informar a mesma chave com `PRIVMSG_ANDROID_KEYSTORE=/caminho/para/debug.keystore ./build.sh`; esse processo espera o alias e a senha de depuração definidos no script. A compilação não é reproduzível byte a byte.

Para assinar uma compilação **release**, forneça uma chave já existente fora desta árvore, seu alias e as duas senhas como variáveis de ambiente. O script não cria nem copia chave release. Por exemplo, em um shell Bash, leia as senhas sem imprimi-las na tela nem colocá-las na linha de comando:

```sh
read -rs -p 'Senha do keystore: ' PRIVMSG_RELEASE_STORE_PASS; printf '\n'
read -rs -p 'Senha da chave: ' PRIVMSG_RELEASE_KEY_PASS; printf '\n'
export PRIVMSG_RELEASE_STORE_PASS PRIVMSG_RELEASE_KEY_PASS
PRIVMSG_ANDROID_BUILD_MODE=release \
PRIVMSG_RELEASE_KEYSTORE=/caminho/externo/release.keystore \
PRIVMSG_RELEASE_KEY_ALIAS=alias-existente \
PRIVMSG_ANDROID_NDK=/caminho/para/android-ndk ./build.sh
unset PRIVMSG_RELEASE_STORE_PASS PRIVMSG_RELEASE_KEY_PASS
```

Cada compilação release publica o APK e seu `.idsig` em um novo diretório sob `dist/releases/`; o build informa os caminhos. O par é verificado antes da publicação e as versões anteriores são preservadas. A publicação não garante durabilidade em caso de falta de energia. O arquivo `.idsig` contém a assinatura v4 para instalação incremental e deve acompanhar exatamente o APK correspondente. O APK também é assinado de forma compatível com sua versão mínima do Android; o modo debug gera seu próprio `.idsig`. Variáveis de ambiente podem ser acessíveis a processos com permissões suficientes, e a chave e suas cópias devem permanecer privadas. Uma release assinada com chave distinta **não atualiza** o aplicativo já instalado com a chave de depuração. Assinar não resolve a verificação de fontes nem as pendências de licença.

O transporte Android usa Arti 2.9.0, com cliente e serviços onion, vanguards e supervisão do processo. O código antigo C Tor fica apenas nos testes de compatibilidade; o APK não inclui o processo C Tor e não faz fallback por IP. A coleta de avisos e as pendências de licenças estão em [docs/licencas-arti.md](docs/licencas-arti.md). Os executáveis GnuPG e suas bibliotecas vêm de pacotes Termux adaptados para Android; a correspondência exata entre receitas de código-fonte e binários ainda precisa ser resolvida antes da redistribuição. Consulte [GPG-ANDROID-EXPERIMENTAL.md](GPG-ANDROID-EXPERIMENTAL.md).

## Primeiro uso

1. Abra o aplicativo nos dois aparelhos e toque em **Criar perfil**. O início do Tor e a publicação do endereço onion podem levar alguns minutos. Para receber com a tela fechada, ative a conexão em segundo plano no aplicativo e permita as notificações; o Android ainda pode interromper o processo.

No menu **⋮**, abra **Notificações de mensagens** para conferir a permissão e o canal **Mensagens** nas configurações do Android. Ative os avisos em pop-up nesse canal se quiser vê-los na tela. Para instalações existentes, o Android preserva as configurações anteriores do canal. Ative também **Conexão em segundo plano** no menu para continuar conectado quando sair da conversa. As notificações indicam a chegada sem mostrar nome ou conteúdo.
2. Em um aparelho, toque em **+** e escolha **Criar convite**. **Nome do chat** identifica o contato no seu aparelho. **Apelido** é como o contato verá você no dele. Você também pode escolher **Usar apelido aleatório** para gerar um nome como `QuietOtter` para essa relação. No outro aparelho, toque em **+** e escolha **Aceitar convite**, cole o convite e escolha seu próprio apelido. A conversa recebida é aberta com o apelido assinado pelo criador. Esse apelido não pode ser editado pelo contato. Convites antigos continuam válidos e aparecem como **Contato privado** quando não trazem apelido.
3. Compartilhe o convite por um canal privado. Ele expira em um dia e pode ser usado uma vez. Quem tiver acesso ao convite também poderá ver o apelido nele. Para ler o QR no próprio aplicativo, abra **Aceitar convite**, toque em **Escanear QR** e permita o uso da câmera. O QR preenche o formulário; revise e aceite o convite normalmente. Convites grandes demais para um único QR continuam disponíveis para cópia ou compartilhamento.
4. Se aparecer **Aguardando confirmação do convite**, mantenha os dois aplicativos conectados até o aceite chegar. O app avisa se o convite expirou, já está adicionado neste aparelho ou se o criador confirmar que ele já foi utilizado. Para enviar essa última confirmação, o criador precisa estar conectado e ter consumido o convite com uma versão que guarde a informação necessária. Quando a comparação estiver disponível, toque em **Comparar fingerprints** em cada aparelho. Compare os dois valores presencialmente ou por outro canal independente. A sua fingerprint deve coincidir com a que aparece como contato no outro aparelho, e vice-versa. Ambos devem confirmar a comparação. A confirmação de fingerprints por QR ainda não está disponível.
5. **Contato verificado** indica que os dois lados confirmaram as fingerprints. Em cada mensagem enviada, um visto indica que o aplicativo destinatário validou e guardou a mensagem; dois vistos indicam que ela apareceu na área visível da conversa ativa do destinatário. A exibição não prova que a pessoa leu ou compreendeu o conteúdo. As confirmações de leitura informam ao contato essa atividade e exigem versões compatíveis nos dois aparelhos.

Ao criar um convite, escolha **Tor**, que é o padrão, ou **Nostr**. Relações existentes mantêm o transporte com que foram criadas. O Nostr nesta versão usa o relay fixo `relay.nostr.net` por uma conexão direta: ele pode ver seu IP e metadados e correlacionar suas conversas pelo IP. O aplicativo tenta solicitar a exclusão dos eventos de envio depois de validar e guardar o recibo. O pedido pode falhar e um relay ou observador pode manter cópias; a expiração também depende do relay. A velocidade varia e não é garantida. O app avisa quem aceita um convite Nostr antes de se conectar. O protocolo próprio e as limitações estão descritos em [docs/nostr-v3.md](docs/nostr-v3.md).

É possível manter até 16 contatos, cada um com chaves próprias. Relações Tor também têm endereços onion distintos; o Tor é compartilhado entre elas para evitar uma inicialização completa por contato, mas cada endereço ainda precisa ser publicado na rede. As conversas continuam individuais, com um aparelho por pessoa. O histórico mantém até 500 itens por relação; quando necessário, os itens mais antigos já recebidos ou entregues são removidos, inclusive seus anexos guardados no aplicativo. Envios pendentes não são removidos para abrir espaço. Mensagens pendentes ficam em fila por até sete dias. A entrega exige que os aplicativos estejam conectados simultaneamente; não há caixa postal offline, grupos nem sincronização entre dispositivos.

Apelidos anônimos antigos no formato `Anônimo` seguido de oito caracteres hexadecimais são atualizados para o novo formato após a confirmação da relação. Cada aplicativo comunica seu próprio novo apelido ao contato por uma mensagem assinada e cifrada. Os dois aparelhos precisam estar atualizados e conectados para concluir a mudança. O nome local do chat escolhido pelo usuário é preservado. Versões antigas não informavam se o apelido havia sido digitado ou gerado. Um apelido escolhido manualmente que coincida exatamente com o formato antigo também será migrado.

Use o botão de anexar na conversa para escolher um arquivo, áudio ou vídeo já existente. Os dois participantes precisam ter uma versão que aceite anexos: uma versão antiga não os receberá, e o envio permanecerá pendente. Cada arquivo pode ter até 50 MiB; o espaço total reservado para anexos é de 200 MiB por aparelho. Os fragmentos são assinados, cifrados e reenviados quando necessário; arquivos grandes podem demorar. O destinatário escolhe onde salvar uma cópia, e pode excluir o anexo do aplicativo. O remetente também pode remover anexos concluídos ou cancelar um envio pendente; um arquivo cuja transferência já estiver em andamento ainda poderá chegar ao destinatário.

Na conversa, **Gravar áudio** permite gravar até dois minutos, ouvir uma prévia, cancelar ou enviar. A permissão de microfone é solicitada ao abrir o gravador. A opção **Voz distorcida**, desligada por padrão, torna a voz mais grave e lenta; a voz ainda pode ser reconhecida e o efeito não garante anonimato. A captura e a prévia ficam em memória; ao enviar, o áudio é guardado na fila de anexos cifrados. Versões com suporte a anexos podem receber o áudio como arquivo WAV; para reproduzi-lo diretamente na conversa, atualize o aplicativo. Não há gravação de vídeo no aplicativo.

Para ouvir um áudio recebido ou enviado, toque em **Ouvir áudio** no balão; toque em **Parar áudio** para interromper. O aplicativo lê os fragmentos cifrados sob demanda e mantém apenas um bloco decifrado em memória, sem criar uma cópia temporária comum. WAV, MP3, M4A/AAC, Ogg/Opus e outros contêineres de áudio comuns são reconhecidos; a reprodução efetiva depende dos codecs do Android. Um arquivo ausente, corrompido ou incompatível é recusado. Para que a pessoa que recebe tenha o botão, ela também precisa atualizar o aplicativo.

O teste de áudio usa amostras sintéticas para verificar a fila, persistência cifrada, perda de recibo e deduplicação após reinício. Uma sonda isolada no Galaxy S20 FE verificou a permissão, uma captura breve e a reprodução dos dois modos; veja [tests/device_voice/README.md](tests/device_voice/README.md). Outro ensaio trocou áudios sintéticos normais e graves, com bytes e recibos conferidos, nos dois sentidos entre o Galaxy e um perfil Linux usando Tor real; veja [tests/instrumentation/README.md](tests/instrumentation/README.md). O envio de uma gravação entre dois aparelhos Android ainda precisa ser testado.

Para responder diretamente a uma mensagem, arraste o balão para a esquerda ou toque em **Responder**. A prévia aparece antes do envio e pode ser cancelada. Ao abrir uma conversa e ao enviar ou receber uma mensagem, o aplicativo vai até as mensagens mais recentes. A referência da resposta é assinada e cifrada junto com o texto. Se a mensagem original não estiver disponível, a prévia informa isso. Uma versão antiga recebe o texto, mas não mostra a referência; para ambos verem a resposta vinculada, atualizem o aplicativo.

As mensagens recebidas geram uma notificação genérica, sem texto ou nome do contato. No Android 13 ou superior é necessário permitir notificações. A conexão opcional em segundo plano mostra uma notificação persistente e pode consumir bateria; ela não garante que o Android manterá o aplicativo ativo.

Para interromper a comunicação, abra a conversa e escolha **Bloquear contato**. Para removê-la deste aparelho, use **Encerrar relação**. Assinaturas que não correspondem à chave fixada são rejeitadas. No Nostr, o aplicativo também suspende a relação e informa **Chave alterada** se uma tentativa de nova chave for comprovada pela identidade Nostr já fixada e pelo token do convite ainda válido. Isso não detecta todas as trocas e o aplicativo não oferece rotação autenticada de chave GPG. Se houver dúvida sobre a identidade ou perda de aparelho, peça ao contato que encerre a relação antiga; criem outro convite e comparem novamente as duas fingerprints por um canal independente.

## Privacidade e limites

O aplicativo solicita ao teclado que não personalize o aprendizado nos campos de texto; teclados podem ignorar essa solicitação e ainda têm acesso ao que é digitado. As regras de extração excluem os dados do aplicativo de backup e transferência compatíveis com Android.

Em **⋮ → Configurações**, escolha o idioma do aplicativo entre português do Brasil e inglês dos Estados Unidos. A escolha é guardada neste aparelho.

O PRIVMSG bloqueia capturas de tela por padrão. Para mudar essa preferência, abra **⋮ → Configurações** no aplicativo e use a opção **Permitir capturas de tela**. Também é possível acessar **Configurações** mantendo pressionado o ícone do PRIVMSG na tela inicial ou na gaveta de aplicativos. A escolha vale para todas as telas do app, inclusive conversas e convites, e é mantida ao reabrir o app.

O convite é um segredo. A geração e a leitura do QR ocorrem no aplicativo, com as imagens e o texto processados em memória. Ao copiar ou compartilhar o convite, outros aplicativos e o histórico da área de transferência podem reter uma cópia. No Android 13 e posterior o aplicativo sinaliza a cópia como sensível, mas essa sinalização não impede que aplicativos com acesso à área de transferência a leiam nem garante sua exclusão.

Os contatos, o histórico e os fragmentos de anexos armazenados pelo aplicativo são cifrados usando o Android Keystore. Cada chave privada GnuPG nova é protegida por uma senha aleatória da relação, guardada no estado cifrado; relações antigas são migradas quando o chaveiro é usado. A senha é passada por um canal FIFO privado, sem argumento de linha de comando ou arquivo comum. Isso protege uma cópia isolada da pasta de chaves, mas um aparelho comprometido pode expor tanto as chaves quanto o estado que guarda as senhas. A migração registra sua senha antes de alterar as chaves e pode ser retomada após interrupção; voltar ao APK anterior não reverte a migração nem permite usar as chaves protegidas.

O Arti mantém seu estado, cache e chaves onion em arquivos privados do aplicativo, sem criptografia adicional pelo Keystore. Relações criadas pelo Arti usam chaves em formato próprio; voltar à versão antiga pode torná-las inacessíveis, pois a conversão inversa não foi implementada. Uma cópia exportada fica sob as regras do local escolhido pelo usuário e pode não estar cifrada. Os nomes internos dos fragmentos usam identificadores aleatórios, mas a estrutura e os tamanhos aproximados dos arquivos ainda podem revelar quantos fragmentos pertencem a uma relação para quem inspecionar o armazenamento. Histórico e mensagens pendentes ainda não oferecem retenção configurável separada. Encerrar uma relação removeu seus dados e chaves no ensaio descrito abaixo, mas não garante exclusão física de backups, snapshots ou memória flash.

Um aparelho comprometido pode expor conversas e chaves. O Tor dificulta identificar as pontas da conexão, mas não impede toda correlação de horários e volumes de tráfego. As assinaturas OpenPGP podem demonstrar autoria a terceiros. O uso convencional de OpenPGP não oferece sigilo futuro: a obtenção posterior de uma chave privada pode permitir decifrar mensagens antigas capturadas.

## Testes

Os testes abaixo usam identidades sintéticas e GnuPG real no Linux. Também precisam das ferramentas indicadas nos respectivos scripts e de acesso à rede para obter dependências verificadas:

```sh
./tests/openpgp/run.sh
./tests/backend/run.sh
./tests/nostr/run_backend_attachments.sh
./tests/signing/run.sh
./tests/test-tor-host.sh
./tests/attachments/run.sh
./tests/tor_shutdown/test-dynamic.sh
```

Os testes de backend simulam Android, Keystore e o transporte; o teste SOCKS simula o proxy. O teste adicional `./tests/backend_tor/run.sh` usa Tor e GnuPG reais no Linux, mas simula adaptadores Android e armazenamento. Os ensaios de Nostr também incluem testes do helper contra o relay real, separados dos testes com relay simulado. Nenhum desses testes de host comprova sozinho o funcionamento dos processos nativos ou do ciclo de vida no Android.

Uma sonda isolada no Galaxy S20 FE usou dois perfis sintéticos no mesmo aparelho com GnuPG, Keystore, helper ARM64 e relay Nostr reais. Ela verificou texto e áudios normais e graves nos dois sentidos, leitura de blocos e reprodução pelo MediaPlayer, recibos autenticados, perda de recibo injetada, reinício e deduplicação. A sonda simulou o adaptador Arti; uma conversa Nostr entre dois aparelhos Android ainda precisa de teste. As instruções estão em [tests/nostr_device/README.md](tests/nostr_device/README.md).

O scanner passou em testes de decodificação de convites sintéticos v1/v2/v3, rotações e ciclos de abertura e fechamento da câmera do S20. O teste óptico com um QR físico, bem como a prévia em câmeras frontais e outros modelos, ainda precisa ser concluído. Veja [tests/qr_scanner/README.md](tests/qr_scanner/README.md) e [tests/device_qr_scanner/README.md](tests/device_qr_scanner/README.md).

Em um Samsung Galaxy S20 FE com Android 13, foram exercitados GnuPG ARM64, Keystore e um serviço onion real. Uma conversa sintética entre o Galaxy e um perfil Linux descartável verificou a comparação bilateral de fingerprints, mensagens nos dois sentidos, confirmação de entrega, perda de confirmação, reinício, reenvio com deduplicação e encerramento da relação. Na atualização com anexos, outro ensaio isolado no mesmo modelo trocou um áudio sintético do Android para o Linux e um vídeo sintético no sentido inverso, conferindo os bytes; o vídeo também passou por perda de recibo e reinício. As amostras usam bytes gerados, sem testar reprodução de mídia. Uma execução separada do teste host com dois processos Tor não conseguiu completar o convite no prazo, e a conexão mostrou grande variação de tempo. Outros modelos e o fluxo atualizado entre dois aparelhos Android ainda precisam de teste. As instruções e restrições do ensaio estão em [tests/device_peer/README.md](tests/device_peer/README.md).

As decisões e o histórico técnico estão em [PORTABILIDADE.md](PORTABILIDADE.md) e [TOR_ANDROID.md](TOR_ANDROID.md); alguns trechos descrevem uma prévia anterior. A investigação inicial e seus limites estão em [docs/arti-android.md](docs/arti-android.md), e os critérios da integração estão em [docs/arti-integracao-criterios.md](docs/arti-integracao-criterios.md).

## iOS

O diretório [ios/](ios/README.md) contém uma interface inicial em SwiftUI, modelos do protocolo e testes de validação. **Ainda não é um mensageiro funcional:** Tor, GnuPG, armazenamento e entrega de mensagens não foram integrados, e não há instalador iOS. A investigação e os requisitos de interoperabilidade estão em [docs/ios](docs/ios/README.md).

### Caixa postal experimental nesta branch

Em **Configurações**, informe um endpoint `ws://127.0.0.1:PORTA` nos dois aparelhos. Cada endereço aponta para um túnel local preparado pelo testador até o mesmo relay. O relay de teste confere a URL no desafio NIP-42. Configure os túneis com a mesma porta anunciada por ele. O campo começa vazio. Crie uma nova relação Nostr e confirme as identidades. O app mostra o transporte negociado. Os convites, o aceite e a confirmação inicial continuam a usar a conexão Nostr ao vivo. Tor e relações anteriores conservam o comportamento original.

O relay recebe envelopes NIP-59 com textos, fragmentos de áudio e arquivos ou recibos já cifrados e assinados por OpenPGP. A autenticação NIP-42 revela a chave pública Nostr da relação ao relay. Ele vê também o destinatário do envelope, a origem da conexão (ou do túnel), os horários de chegada, tamanhos, volumes e pedidos de exclusão. Pode correlacionar as sessões e guardar cópias. O relay de teste aplica retenção de sete dias. A exclusão é solicitada após a persistência local.

“Na fila” indica que falta o ACK do relay. “Aguardando destinatário” indica que o relay aceitou o envelope. ✓ e ✓✓ exigem recibos OpenPGP do contato. A fila, o histórico, os recibos pendentes e os identificadores usados para evitar duplicatas ficam no estado cifrado do app. Os identificadores de deduplicação permanecem enquanto a relação existir, inclusive após a rotação do histórico. O limite de tamanho do estado local também se aplica a esses registros. Em caso de rejeição ou vencimento, segure o balão e escolha **Reenviar**. O prazo é renovado com o mesmo identificador. Áudios e anexos usam a caixa postal quando ambos os lados anunciam suporte a arquivos. Em outras relações, continuam no transporte ao vivo. O modo de caixa postal desta versão permite responder a textos e ainda não oferece edição deles. A entrega de áudio e arquivos pela caixa postal entre dois aparelhos permanece pendente de teste físico.

A abertura do aplicativo e o retorno da rede solicitam sincronização. Em segundo plano o WorkManager agenda trabalho com rede, em intervalos mínimos de 15 minutos, sujeito a Doze, bateria, restrições do fabricante, disponibilidade do túnel e acesso ao Keystore. Após uma parada forçada pelo Android, abra o app novamente. Para pausar a caixa postal, deixe o campo vazio. Relações negociadas ficam vinculadas ao endpoint local original.

**Build e teste local.** Além das ferramentas nativas descritas acima, use JDK 17, Gradle 9.4.1, SDK Android 37.0 e Build Tools 37.0.0. Defina `ANDROID_HOME` e, se necessário, `PRIVMSG_GRADLE` com o executável do Gradle. O build usa AGP 9.2.1 para incorporar AndroidX WorkManager 2.12.0 e mesclar o manifesto. Para um segundo ícone e dados descartáveis no mesmo aparelho, use `PRIVMSG_DISPOSABLE=1 ./build.sh`. O ícone **Privmsg Laboratório** corresponde a `one.gentoober.privmsg.mailboxlab`. Execute `PRIVMSG_MAILBOX_ONLY=1 ./tests/backend/run.sh` para o backend Java, helper Rust e relay local. O ensaio em dois Androids está no [roteiro de teste](docs/ROTEIRO-TESTE-DOIS-ANDROIDS.md).

A sonda opcional usa exclusivamente o UID de laboratório. Depois do build descartável, `tests/mailbox_device/build.sh` gera `dist/mailbox-lab-probe.apk`. Instale os dois APKs de laboratório no aparelho escolhido, permita notificações no **Privmsg Laboratório** e execute `python3 tests/mailbox_device/run.py /caminho/para/adb SERIAL_DO_APARELHO`. A sonda cria um relay temporário no computador, abre uma porta reversa por USB, verifica OpenPGP com chaves sintéticas, testa Configurações, o agendamento com rede e a notificação. Ao terminar, remove o mapeamento USB e deixa a caixa postal desligada.

**Rollback.** Para pausar o recurso preservando o histórico, apague o endpoint em Configurações. Para retomar, reponha o mesmo endpoint e o mesmo túnel. O pacote habitual do celular continua disponível ao lado do pacote de laboratório. Para inspecionar ou compilar o código anterior em uma pasta separada, execute `git worktree add --detach ../privmsg-antes-da-caixa f16e02c`. Essa operação preserva a branch de desenvolvimento.
