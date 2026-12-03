# Privmsg — experimental

<img src="assets/privmsg-icon.png" alt="Ícone do Privmsg" width="128">

Converse individualmente e compartilhe arquivos usando serviços onion do Tor e mensagens OpenPGP assinadas e cifradas. O aplicativo não pede telefone, e-mail, nome civil ou cadastro. Cada relação tem suas próprias chaves e seu próprio endereço onion; os apelidos são locais. Este é um projeto separado, inspirado no [encmsg](https://github.com/gentoober-one/encmsg).

**Esta versão é experimental e não passou por auditoria independente. Use apenas dados e mensagens de teste.** A conversa entre dois aparelhos Android ainda precisa ser verificada. Há limitações de proteção local e de distribuição dos componentes descritas abaixo. O [estado do desenvolvimento e os testes pendentes](docs/estado-desenvolvimento.md) registra os ensaios realizados e as limitações conhecidas.

## Instalação para desenvolvimento

O APK é destinado a Android 10 ou superior em aparelhos **arm64-v8a**. Para compilá-lo em Linux x86-64, instale Java, `keytool`, `curl`, `unzip`, `zip`, `sha256sum`, `dpkg-deb`, `patchelf`, Python 3.11 ou superior, um compilador Rust/Cargo com o alvo `aarch64-linux-android` e um Android NDK para Linux. Instale também `adb` para usar USB. O Arti 2.9.0 é compilado a partir do pacote oficial fixado por hash e seu `Cargo.lock`; a compilação usa diretórios próprios e não altera o SDK global nem o chaveiro GnuPG pessoal:

```sh
PRIVMSG_ANDROID_NDK=/caminho/para/android-ndk ./build.sh
adb install dist/privmsg-android-experimental.apk
```

A compilação inclui o helper X25519 de `tools/onion-auth`, com dependências fixadas em `Cargo.lock`. Para reutilizar um helper ARM64 já compilado durante testes, informe `PRIVMSG_ONION_AUTH_BIN=/caminho/para/helper` junto das variáveis do build. A autorização de cliente v2 permanece experimental; veja [suas limitações](docs/defesas-onion-arti.md).

O APK gerado é assinado com uma chave local de **depuração**, criada em `build/debug.keystore`. Guarde essa chave em local privado se precisar atualizar sua própria instalação: um APK assinado por outra chave não atualiza o aplicativo instalado. Essa assinatura serve para desenvolvimento; não estabelece a identidade de um publicador e não é apropriada para uma publicação de produção. Para atualizar uma instalação de desenvolvimento existente, é possível informar a mesma chave com `PRIVMSG_ANDROID_KEYSTORE=/caminho/para/debug.keystore ./build.sh`; esse processo espera o alias e a senha de depuração definidos no script. A compilação não é reproduzível byte a byte.

O transporte Android usa Arti 2.9.0, com cliente e serviços onion, vanguards e supervisão do processo. O código antigo C Tor fica apenas nos testes de compatibilidade; o APK não inclui o processo C Tor e não faz fallback por IP. A coleta de avisos e as pendências de licenças estão em [docs/licencas-arti.md](docs/licencas-arti.md). Os executáveis GnuPG e suas bibliotecas vêm de pacotes Termux adaptados para Android; a correspondência exata entre receitas de código-fonte e binários ainda precisa ser resolvida antes da redistribuição. Consulte [GPG-ANDROID-EXPERIMENTAL.md](GPG-ANDROID-EXPERIMENTAL.md).

## Primeiro uso

1. Abra o aplicativo nos dois aparelhos e toque em **Criar perfil**. O início do Tor e a publicação do endereço onion podem levar alguns minutos. Para receber com a tela fechada, ative a conexão em segundo plano no aplicativo e permita as notificações; o Android ainda pode interromper o processo.
2. Em um aparelho, toque em **Criar convite**, escolha um apelido local e envie o convite por um canal privado. No outro, toque em **Aceitar convite**, escolha um apelido local e cole o convite. Ele expira em um dia e pode ser usado uma vez.
3. Abra a conversa em cada aparelho e toque em **Comparar fingerprints**. Compare os dois valores presencialmente ou por outro canal independente: a sua fingerprint deve coincidir com a que aparece como contato no outro aparelho, e vice-versa. Ambos devem confirmar a comparação. A função de QR ainda não está disponível.
4. Com a verificação concluída nos dois lados, escreva e envie a mensagem. **Aguardando conexão** indica que o envio ainda não foi confirmado; **Entregue** significa que o aplicativo destinatário validou e guardou a mensagem. Não é recibo de leitura.

É possível manter até 16 contatos, cada um com chaves e endereço onion próprios. As conversas continuam individuais, com um aparelho por pessoa. O Tor é compartilhado entre as relações para evitar uma inicialização completa por contato, mas cada endereço ainda precisa ser publicado na rede. O histórico mantém até 500 itens por relação; quando necessário, os itens mais antigos já recebidos ou entregues são removidos, inclusive seus anexos guardados no aplicativo. Envios pendentes não são removidos para abrir espaço. Mensagens pendentes ficam em fila por até sete dias. A entrega exige que os aplicativos estejam conectados simultaneamente; não há caixa postal offline, grupos nem sincronização entre dispositivos.

Use o botão de anexar na conversa para escolher um arquivo, áudio ou vídeo já existente. Os dois participantes precisam ter uma versão que aceite anexos: uma versão antiga não os receberá, e o envio permanecerá pendente. Cada arquivo pode ter até 50 MiB; o espaço total reservado para anexos é de 200 MiB por aparelho. Os fragmentos são assinados, cifrados e reenviados quando necessário; arquivos grandes podem demorar na rede Tor. O destinatário escolhe onde salvar uma cópia, e pode excluir o anexo do aplicativo. O remetente também pode remover anexos concluídos ou cancelar um envio pendente; um arquivo cuja transferência já estiver em andamento ainda poderá chegar ao destinatário. Não há gravação de voz ou vídeo dentro do aplicativo.

Para responder diretamente a uma mensagem, arraste o balão para a esquerda ou toque em **Responder**. A prévia aparece antes do envio e pode ser cancelada. Ao abrir uma conversa, o aplicativo vai até as mensagens mais recentes; ao percorrer o histórico, as atualizações mantêm sua posição. A referência da resposta é assinada e cifrada junto com o texto. Se a mensagem original não estiver disponível, a prévia informa isso. Uma versão antiga recebe o texto, mas não mostra a referência; para ambos verem a resposta vinculada, atualizem o aplicativo.

As mensagens recebidas geram uma notificação genérica, sem texto ou nome do contato. No Android 13 ou superior é necessário permitir notificações. A conexão opcional em segundo plano mostra uma notificação persistente e pode consumir bateria; ela não garante que o Android manterá o aplicativo ativo.

Para interromper a comunicação, abra a conversa e escolha **Bloquear contato**. Para removê-la deste aparelho, use **Encerrar relação**. Se aparecer **Chave alterada**, a conversa é suspensa: encerre a relação, crie outro convite e compare novamente as duas fingerprints. Ao perder um aparelho, peça ao contato que encerre a relação antiga e repitam esse processo com novas chaves.

## Privacidade e limites

O aplicativo solicita ao teclado que não personalize o aprendizado nos campos de texto; teclados podem ignorar essa solicitação e ainda têm acesso ao que é digitado. As regras de extração excluem os dados do aplicativo de backup e transferência compatíveis com Android.

Os contatos, o histórico e os fragmentos de anexos armazenados pelo aplicativo são cifrados usando o Android Keystore. O Arti mantém seu estado, cache e chaves onion em arquivos privados do aplicativo, sem criptografia adicional pelo Keystore. Relações criadas pelo Arti usam chaves em formato próprio; voltar à versão antiga pode torná-las inacessíveis, pois a conversão inversa não foi implementada. Uma cópia exportada fica sob as regras do local escolhido pelo usuário e pode não estar cifrada. Os nomes internos dos fragmentos usam identificadores aleatórios, mas a estrutura e os tamanhos aproximados dos arquivos ainda podem revelar quantos fragmentos pertencem a uma relação para quem inspecionar o armazenamento. As chaves privadas GnuPG, porém, não têm senha, e histórico e mensagens pendentes ainda não oferecem retenção configurável separada. Encerrar uma relação removeu seus dados e chaves no ensaio descrito abaixo, mas não garante exclusão física de backups, snapshots ou memória flash.

Um aparelho comprometido pode expor conversas e chaves. O Tor dificulta identificar as pontas da conexão, mas não impede toda correlação de horários e volumes de tráfego. As assinaturas OpenPGP podem demonstrar autoria a terceiros. O uso convencional de OpenPGP não oferece sigilo futuro: a obtenção posterior de uma chave privada pode permitir decifrar mensagens antigas capturadas.

## Testes

Os testes abaixo usam identidades sintéticas e GnuPG real no Linux. Também precisam das ferramentas indicadas nos respectivos scripts e de acesso à rede para obter dependências verificadas:

```sh
./tests/openpgp/run.sh
./tests/backend/run.sh
./tests/test-tor-host.sh
./tests/attachments/run.sh
./tests/tor_shutdown/test-dynamic.sh
```

Os testes de backend simulam Android, Keystore e Tor; o teste SOCKS simula o proxy. O teste adicional `./tests/backend_tor/run.sh` usa Tor e GnuPG reais no Linux, mas simula adaptadores Android e armazenamento. Nenhum desses testes de host comprova sozinho o funcionamento dos processos nativos ou do ciclo de vida no Android.

Em um Samsung Galaxy S20 FE com Android 13, foram exercitados GnuPG ARM64, Keystore e um serviço onion real. Uma conversa sintética entre o Galaxy e um perfil Linux descartável verificou a comparação bilateral de fingerprints, mensagens nos dois sentidos, confirmação de entrega, perda de confirmação, reinício, reenvio com deduplicação e encerramento da relação. Na atualização com anexos, outro ensaio isolado no mesmo modelo trocou um áudio sintético do Android para o Linux e um vídeo sintético no sentido inverso, conferindo os bytes; o vídeo também passou por perda de recibo e reinício. As amostras usam bytes gerados, sem testar reprodução de mídia. Uma execução separada do teste host com dois processos Tor não conseguiu completar o convite no prazo, e a conexão mostrou grande variação de tempo. Outros modelos e o fluxo atualizado entre dois aparelhos Android ainda precisam de teste. As instruções e restrições do ensaio estão em [tests/device_peer/README.md](tests/device_peer/README.md).

As decisões e o histórico técnico estão em [PORTABILIDADE.md](PORTABILIDADE.md) e [TOR_ANDROID.md](TOR_ANDROID.md); alguns trechos descrevem uma prévia anterior. A investigação inicial e seus limites estão em [docs/arti-android.md](docs/arti-android.md), e os critérios da integração estão em [docs/arti-integracao-criterios.md](docs/arti-integracao-criterios.md).

## iOS

O diretório [ios/](ios/README.md) contém uma interface inicial em SwiftUI, modelos do protocolo e testes de validação. **Ainda não é um mensageiro funcional:** Tor, GnuPG, armazenamento e entrega de mensagens não foram integrados, e não há instalador iOS. A investigação e os requisitos de interoperabilidade estão em [docs/ios](docs/ios/README.md).
