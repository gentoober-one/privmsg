# Privmsg para iOS — código em desenvolvimento

Este diretório contém um projeto SwiftUI inicial para iPhone e iPad. **Ainda não
é um mensageiro funcional:** não cria perfis, convites ou conversas, não executa
Tor nem GnuPG e não envia dados. A interface exibe essas limitações; não use
esta versão para informações privadas. O aplicativo Android e seus binários não
são reutilizáveis diretamente no iOS.

## Abrir e compilar em um Mac

São necessários macOS, Xcode com SDK para iOS, ferramentas de linha de comando
do Xcode e [XcodeGen](https://github.com/yonaskolb/XcodeGen). Com Homebrew, o
XcodeGen pode ser instalado com `brew install xcodegen`.

```sh
cd ios
xcodegen generate
open PrivmsgIOS.xcodeproj
```

Selecione o esquema `PrivmsgIOS` e um simulador para compilar e executar. O
projeto define iOS 17 como versão mínima; pode ser compilado para versões mais
recentes com um Xcode compatível. Para um dispositivo físico, selecione em
**Signing & Capabilities** uma equipe Apple válida e um identificador de pacote
único, conforme sua conta, e escolha o dispositivo como destino. Um IPA
compartilhável exige assinatura e distribuição apropriadas; este projeto não
inclui certificado nem gera um instalador assinado automaticamente.

Como alternativa, após gerar o projeto, pode-se verificar a compilação no
simulador com:

```sh
xcodebuild -project PrivmsgIOS.xcodeproj -scheme PrivmsgIOS \
  -sdk iphonesimulator -configuration Debug CODE_SIGNING_ALLOWED=NO build
```

Esses comandos precisam ser executados em um Mac. O ambiente em que este código
foi preparado não dispõe de Xcode nem do SDK de iOS; a geração do projeto, a
compilação e a execução ainda não foram verificadas.

## Testes do núcleo de protocolo

```sh
cd ios
swift test
```

O pacote `PrivmsgCore` contém modelos e verificações estruturais para dados já
autenticados, além de testes com valores sintéticos. Eles foram executados com
Swift 6.1.3 no Linux. Não testam GnuPG, Tor, a interface SwiftUI nem a execução
no iOS; a compilação do projeto Xcode permanece pendente.

## O que falta

É necessário integrar e testar um mecanismo GnuPG compatível com as restrições
do iOS e um Tor que suporte serviços onion v3, além do armazenamento seguro,
controle de confiança, fila, deduplicação e interoperabilidade com Android. Não
se deve presumir que GPGME substitua o motor GnuPG ou que executáveis usados no
Android funcionem no iOS. Será necessário testar em aparelhos reais, inclusive
reinício, suspensão, rede Tor e ataques ao protocolo. Consulte
[as notas de portabilidade](../docs/ios/README.md) e
[o protocolo](../docs/ios/PROTOCOLO.md).
