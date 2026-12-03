# Sonda Android isolada do Arti

Esta sonda é um pacote de teste independente, `one.gentoober.artiprobe`, sem UID compartilhado e sem acesso ao aplicativo Privmsg, às suas chaves ou aos seus contatos. Ela inicia o executável Arti ARM64 em um processo privado, usa estado, chaves e listeners sintéticos, gera dois endereços onion distintos e testa os dois por SOCKS5 `ATYP=3` sobre a rede real. A porta SOCKS é criada em loopback automático e obtida de um arquivo novo, com validação estrita do endereço. O proxy DNS fica desligado. O teste só passa após respostas dos dois serviços, parada do processo e verificação de que as identidades persistem. Uma identidade gerada, porta aberta ou processo ativo, isoladamente, não comprova que o serviço foi publicado.

O artefato Arti 2.9.0 foi compilado de crates.io com `--locked`, sem features padrão e com `tokio,rustls-ring,static-sqlite,onion-service-client,onion-service-service,onion-service-cli-extra,vanguards,harden`. Uma variante anterior com `harden`, mas sem a ferramenta de migração, respondeu aos dois serviços no S20 FE; a variante completa passou no teste de exclusão mútua e morte do pai. O executável oficial é empacotado como `libarti.so` somente na sonda. Essa sonda, isoladamente, não comprova a integração do Arti com o aplicativo: ela não exercita migração de chaves, reconfiguração com sinais, respostas OpenPGP, ciclo de vida em segundo plano nem outra ponta C Tor.

Para repetir, prepare o cache Android do projeto e um Arti ARM64 compilado para Android API 29. Os caminhos padrão de NDK e cache da sonda refletem o ambiente de desenvolvimento e podem não existir em outra máquina; configure `PRIVMSG_ARTI_ANDROID_BIN`, `PRIVMSG_ANDROID_STRIP` e `PRIVMSG_ARTI_PROBE_WORK` para os caminhos locais antes de executar `tests/arti_android/build.sh`. Para incluir e testar o supervisor compilado pelo projeto, use `PRIVMSG_PROBE_SUPERVISOR=1 tests/arti_android/build.sh`. O runner usa o caminho padrão da compilação ou `--apk` para outro caminho:

```sh
python3 tests/arti_android/galaxy_test.py --adb "$PWD/tools/adb-windows" --serial SERIAL --execute
```

Com `--parent-death`, o runner confirma que o filho está vivo, força apenas o processo da sonda a se matar e verifica que o Arti terminou. A sonda com supervisor também verifica que uma segunda instância não adquire o mesmo lock.

O runner recusa prosseguir se o pacote de sonda já existir em qualquer usuário e só remove um pacote que ele mesmo instalou. O teste usa a rede Tor e pode levar vários minutos; falha se o processo parar ou não conseguir conectar aos dois onions dentro do prazo. É possível interrompê-lo sem afetar `one.gentoober.privmsg`.

## Resultado observado no S20 FE

A sonda com `harden` e sem o recurso CLI de migração respondeu aos dois onions (28,4 s e 7,8 s nas respectivas etapas) e releu as identidades após parar Arti. A versão que também inclui `onion-service-cli-extra` iniciou sob supervisor, confirmou SOCKS em loopback e recusou uma segunda instância com o mesmo lock; ao matar o processo Java, o filho foi confirmado vivo antes e ausente depois. Em outro ensaio dessa versão completa, o primeiro onion respondeu em 52,6 s; o segundo não respondeu após mais de cinco minutos e o ensaio foi encerrado para liberar o aparelho. Esses tempos são amostras isoladas, não garantem disponibilidade ou desempenho.
