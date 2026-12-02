# Portabilidade para Android ARM64 — estudo

**Investigação histórica:** este estudo foi escrito antes da integração Android e conserva as hipóteses e tarefas levantadas naquela etapa; as referências a implementação futura e verificações pendentes abaixo não representam necessariamente o estado atual. Consulte o [README](README.md) para o que foi implementado e testado, incluindo a conversa sintética entre Galaxy e Linux. A validação em dois aparelhos Android e as demais limitações ali descritas continuam em aberto.

O estudo original analisava como adaptar o núcleo Linux do protótipo ao Android. A ABI solicitada é `arm64-v8a`.

## GnuPG

O protótipo atual chama `gpg` e depende de `gpg-agent`, além de um diretório exclusivo de chaveiro e sockets locais. Android não inclui esses programas; é necessário fornecer uma build nativa ARM64 de GnuPG, do agente e das bibliotecas exigidas, ou uma integração GPGME que realmente utilize o motor GnuPG. GPGME é a API recomendada pelo próprio projeto GnuPG, mas GPGME sozinho não substitui o motor. O projeto `gnupg-for-java` do Guardian Project fornece um binding JNI para GPGME, mas está arquivado desde 2018 e exige avaliação e atualização antes do uso em Android moderno.

O Termux publica um pacote ARM64 de GnuPG, mas seus programas e bibliotecas são construídos para o prefixo privado do Termux e não podem ser considerados portáveis a outro identificador de aplicativo. Além disso, desde o Android 10 aplicativos que visam a API 29 ou superior não podem executar diretamente arquivos localizados no diretório gravável do aplicativo. Portanto extrair o pacote Termux na pasta do app ou copiar o binário Linux `gpg` não é uma solução. Uma build própria teria de resolver prefixos, bibliotecas, carregamento, localização do `gpg-agent`, diretórios de sockets, processos filhos e a restrição de execução de código nativo empacotado; a abordagem final deve ser verificada em aparelhos reais com as versões Android suportadas. A execução no diretório de bibliotecas nativas ou qualquer outro mecanismo precisa de validação específica e não deve ser presumida funcional.

Na implementação futura, configure um homedir privado por relação, jamais consulte chaves de outros aplicativos, desabilite buscas de chaves e teste fingerprints primárias e subchaves, revogação e expiração. Não armazene senha no APK ou em texto claro. A solução atual Linux cria chaves privadas sem senha; para Android, proteção de material local, renovação, acesso após expiração, backup e restauração ainda exigem projeto e teste. Backup automático, snapshots, registro de erros, notificações, captura de tela e estado em segundo plano também precisam de política explícita.

## Tor

O projeto Guardian Project fornece `tor-android`, com `libtor.so`, serviço para Android e suporte a `arm64-v8a`. Sua documentação apresenta o Maven `https://raw.githubusercontent.com/guardianproject/gpmaven/master` e, no momento desta investigação, a dependência `info.guardianproject:tor-android:0.4.9.17.1`; fixe a versão e verifique a procedência do artefato antes de distribuir. Integrar o serviço ao ciclo de vida Android e demonstrar um onion v3 por relação são trabalhos pendentes.

A aplicação deverá abrir somente listeners em loopback, fornecer o nome onion ao Tor por SOCKS e não resolver o destino localmente, nunca recorrer ao IP direto, limitar recursos e impedir chamadas de rede fora do transporte definido. Avaliar o encerramento de processos, suspensão em segundo plano e restrições de serviços em primeiro plano em cada versão Android suportada. As medições Linux anteriores não provam disponibilidade ou comportamento em Android.

## Licenças e distribuição

Identificar os componentes efetivamente incluídos, suas versões, licenças, avisos e fontes exatas antes de distribuir o APK. O programa GnuPG é distribuído sob GPL versão 3 ou posterior; GPGME tem licença LGPL e componentes específicos podem ter termos diferentes. Bibliotecas nativas transitivas e Tor têm suas próprias licenças. A presença de GPGME não elimina as obrigações associadas à distribuição do motor GnuPG. Esta nota não substitui a análise das licenças e da forma efetiva de distribuição.

## Verificações identificadas no estudo original

- Construir para `arm64-v8a`, inspecionar o APK e a assinatura, instalar e iniciar em aparelho Android ARM64 real.
- Verificar criação de chave e acesso ao agente com keyrings temporários e sem dados identificadores; confirmar que não se acessam outras identidades do aparelho.
- Trocar mensagens assinadas/cifradas entre dois aparelhos por onion real, com confirmação após persistência, perda de recibo, reinício, duplicatas e queda de Tor.
- Comprovar convite alterado, expirado e reutilizado, confirmação bilateral, rejeição de assinatura ausente ou de terceiro, conteúdo corrompido, contexto distinto e suspensão por mudança de chave.
- Inspecionar dados em armazenamento, logs, cache, notificações e após exclusão; avaliar backup, encerramento de processo, suspensão e perda do aparelho.
- Monitorar conexões para verificar o encaminhamento de nomes onion pelo Tor, ausência de consulta DNS de destino e ausência de conexões diretas para contatos. Avaliar o uso de bateria, memória e rede por relação.

Fontes: [APIs GnuPG](https://wiki.gnupg.org/APIs), [manual GPGME](https://www.gnupg.org/documentation/manuals/gpgme/Features.html), [GnuPG for Java](https://github.com/guardianproject/gnupg-for-java), [layout do Termux](https://github.com/termux/termux-packages/wiki/Termux-file-system-layout), [restrições de execução do Android](https://developer.android.com/privacy-and-security/security-best-practices), [Tor Android](https://github.com/guardianproject/tor-android).
