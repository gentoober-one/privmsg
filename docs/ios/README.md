# Privmsg para iOS — preparação

Este diretório registra o trabalho necessário para portar o Privmsg Android para
iOS. Há agora uma [estrutura inicial de aplicativo](../../ios/README.md), mas
**ela não permite trocar mensagens, não gera um IPA assinado e não está pronta
para uso.** A referência de interoperabilidade está em [PROTOCOLO.md](PROTOCOLO.md).

O projeto Android usa GnuPG e Tor próprios do Android. Os binários, o serviço
Android e o acesso ao Android Keystore não funcionam no iOS. Substituí-los por
telas sem criptografia ou por uma biblioteca OpenPGP diferente não satisfaz o
pedido original. É necessário validar uma integração real com GnuPG/GPGME no
iOS, com chaveiro isolado, antes de dizer que o port existe. GPGME é uma API
para motores criptográficos, e não substitui, por si, o motor GnuPG.

O desenvolvimento encontrado aqui roda em Linux/WSL, sem Swift, Xcode ou SDK
do iOS. Portanto não foi possível compilar, assinar, instalar ou testar um app
para iPhone. Para um instalador válido serão necessários um ambiente de build
compatível com o SDK iOS, configuração apropriada de assinatura e distribuição
Apple, além do trabalho de implementação e de testes. Uma instalação de
teste compartilhável depende do método escolhido e de seus requisitos, como
TestFlight ou distribuição ad hoc; não é equivalente a enviar um APK.

## Pontos de implementação

1. Investigar e comprovar a execução de GnuPG no sandbox do iOS; o Android
   inicia executáveis e agentes, comportamento que não deve ser presumido
   disponível em um processo iOS. Verificar licenças e fontes dos componentes.
2. Integrar Tor como biblioteca assinada compatível com iOS, com serviço onion
   v3 e proxy SOCKS local. [Tor.framework](https://github.com/iCepa/Tor.framework)
   é uma candidata, não uma dependência aprovada ou testada neste projeto.
3. Adaptar chaveiro, armazenamento e estados de confiança, com transações
   duráveis para mensagens, fila e deduplicação. Proteger chaves com recursos do
   iOS, sem alegar sigilo que não tenha sido medido e testado.
4. Integrar a interface inicial em português a uma implementação real e verificar
   compatibilidade bidirecional com o Android conforme [PROTOCOLO.md](PROTOCOLO.md).
5. Testar em iPhones reais e Android, incluindo Tor real, suspensão, reinício,
   ataque de substituição de chave, falhas de assinatura, duplicatas, privacidade
   em disco e tráfego de rede antes de distribuir o instalador.

O iOS pode suspender aplicativos em segundo plano. A primeira versão deve
informar que ambas as pessoas precisam manter os aplicativos ativos e online,
sem prometer disponibilidade em segundo plano. A Apple descreve as restrições
de execução em seu [guia de ciclo de vida](https://developer.apple.com/documentation/uikit/managing-your-app-s-life-cycle).

Fontes: [GPGME](https://gnupg.org/software/gpgme/index.html),
[assinatura e perfis de provisionamento da Apple](https://developer.apple.com/documentation/technotes/tn3125-inside-code-signing-provisioning-profiles),
[código assinado no iOS](https://developer.apple.com/documentation/xcode/using-the-latest-code-signature-format).
