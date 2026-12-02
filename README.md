# Privmsg — experimental

<img src="assets/privmsg-icon.png" alt="Ícone do Privmsg" width="128">

Converse por texto com outra pessoa usando serviços onion do Tor e mensagens OpenPGP assinadas e cifradas. O aplicativo não pede telefone, e-mail, nome civil ou cadastro. Cada relação tem suas próprias chaves e seu próprio endereço onion; os apelidos são locais. Este é um projeto separado, inspirado no [encmsg](https://github.com/gentoober-one/encmsg).

**Esta versão é experimental e não passou por auditoria independente. Use apenas dados e mensagens de teste.** A conversa entre dois aparelhos Android ainda precisa ser verificada. Há limitações de proteção local e de distribuição dos componentes descritas abaixo.

## Instalação para desenvolvimento

O APK é destinado a Android 10 ou superior em aparelhos **arm64-v8a**. Para compilá-lo em Linux x86-64, instale Java, `keytool`, `curl`, `unzip`, `zip`, `sha256sum`, `dpkg-deb` e `patchelf`, além de `adb` caso queira instalar pelo USB. A compilação baixa as dependências verificando seus hashes, usa diretórios de trabalho próprios e não altera o SDK global nem o chaveiro GnuPG pessoal:

```sh
./build.sh
adb install dist/privmsg-android-experimental.apk
```

O APK gerado é assinado com uma chave local de **depuração**, criada em `build/debug.keystore`. Guarde essa chave em local privado se precisar atualizar sua própria instalação: um APK assinado por outra chave não atualiza o aplicativo instalado. Essa assinatura serve para desenvolvimento; não estabelece a identidade de um publicador e não é apropriada para uma publicação de produção. Para atualizar uma instalação de desenvolvimento existente, é possível informar a mesma chave com `PRIVMSG_ANDROID_KEYSTORE=/caminho/para/debug.keystore ./build.sh`; esse processo espera o alias e a senha de depuração definidos no script. A compilação não é reproduzível byte a byte.

Os executáveis GnuPG e suas bibliotecas vêm de pacotes Termux adaptados para Android; o Tor vem do Guardian Project. A correspondência exata entre receitas de código-fonte e binários GnuPG ainda não foi demonstrada e precisa ser resolvida antes da redistribuição. Consulte [GPG-ANDROID-EXPERIMENTAL.md](GPG-ANDROID-EXPERIMENTAL.md) e [TOR_ANDROID.md](TOR_ANDROID.md).

## Primeiro uso

1. Abra o aplicativo nos dois aparelhos e toque em **Criar perfil**. Mantenha os aplicativos abertos durante a conexão e a conversa; o início do Tor pode levar alguns minutos.
2. Em um aparelho, toque em **Criar convite**, escolha um apelido local e envie o convite por um canal privado. No outro, toque em **Aceitar convite**, escolha um apelido local e cole o convite. Ele expira em um dia e pode ser usado uma vez.
3. Abra a conversa em cada aparelho e toque em **Comparar fingerprints**. Compare os dois valores presencialmente ou por outro canal independente: a sua fingerprint deve coincidir com a que aparece como contato no outro aparelho, e vice-versa. Ambos devem confirmar a comparação. A função de QR ainda não está disponível.
4. Com a verificação concluída nos dois lados, escreva e envie a mensagem. **Aguardando conexão** indica que o envio ainda não foi confirmado; **Entregue** significa que o aplicativo destinatário validou e guardou a mensagem. Não é recibo de leitura.

Há suporte a uma relação por vez, texto individual e um aparelho por pessoa. Mensagens pendentes ficam em fila por até sete dias; para entregá-las, os dois aplicativos precisam estar abertos. A versão atual não oferece caixa postal offline, anexos, grupos ou sincronização entre dispositivos.

Para interromper a comunicação, abra a conversa e escolha **Bloquear contato**. Para removê-la deste aparelho, use **Encerrar relação**. Se aparecer **Chave alterada**, a conversa é suspensa: encerre a relação, crie outro convite e compare novamente as duas fingerprints. Ao perder um aparelho, peça ao contato que encerre a relação antiga e repitam esse processo com novas chaves.

## Privacidade e limites

O estado do aplicativo é cifrado usando o Android Keystore. As chaves privadas GnuPG, porém, não têm senha, e histórico e mensagens pendentes ainda não oferecem retenção configurável separada. Encerrar uma relação removeu seus dados e chaves no ensaio descrito abaixo, mas não garante exclusão física de backups, snapshots ou memória flash.

Um aparelho comprometido pode expor conversas e chaves. O Tor dificulta identificar as pontas da conexão, mas não impede toda correlação de horários e volumes de tráfego. As assinaturas OpenPGP podem demonstrar autoria a terceiros. O uso convencional de OpenPGP não oferece sigilo futuro: a obtenção posterior de uma chave privada pode permitir decifrar mensagens antigas capturadas.

## Testes

Os testes abaixo usam identidades sintéticas e GnuPG real no Linux. Também precisam das ferramentas indicadas nos respectivos scripts e de acesso à rede para obter dependências verificadas:

```sh
./tests/openpgp/run.sh
./tests/backend/run.sh
./tests/test-tor-host.sh
```

Os testes de backend simulam Android, Keystore e Tor; o teste SOCKS simula o proxy. O teste adicional `./tests/backend_tor/run.sh` usa Tor e GnuPG reais no Linux, mas simula adaptadores Android e armazenamento. Nenhum desses testes de host comprova sozinho o funcionamento dos processos nativos ou do ciclo de vida no Android.

Em um Samsung Galaxy S20 FE com Android 13, foram exercitados GnuPG ARM64, Keystore e um serviço onion real. Uma conversa sintética entre o Galaxy e um perfil Linux descartável verificou a comparação bilateral de fingerprints, mensagens nos dois sentidos, confirmação de entrega, perda de confirmação, reinício, reenvio com deduplicação e encerramento da relação. Outros modelos e uma conversa entre dois aparelhos Android ainda precisam de teste. As instruções e restrições do ensaio estão em [tests/device_peer/README.md](tests/device_peer/README.md).

As decisões e o histórico técnico estão em [PORTABILIDADE.md](PORTABILIDADE.md) e [TOR_ANDROID.md](TOR_ANDROID.md); alguns trechos descrevem uma prévia anterior.

## iOS

O diretório [ios/](ios/README.md) contém uma interface inicial em SwiftUI, modelos do protocolo e testes de validação. **Ainda não é um mensageiro funcional:** Tor, GnuPG, armazenamento e entrega de mensagens não foram integrados, e não há instalador iOS. A investigação e os requisitos de interoperabilidade estão em [docs/ios](docs/ios/README.md).
