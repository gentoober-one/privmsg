# Teste host do adaptador Arti

O teste usa somente perfis, identidades e diretórios temporários sintéticos no Linux; ele não acessa o APK, o telefone ou os diretórios reais do app. O executável informado precisa ser Arti 2.9.0 com `onion-service-client`, `onion-service-service`, `vanguards` e `onion-service-cli-extra`. É necessário `tor` de host, `cc`, Java, curl e o cache de `ecj.jar` preparado pelo `build.sh`.

```sh
ARTI_BIN=/caminho/absoluto/arti ./tests/arti_backend_host/run.sh
```

A suíte usa Tor real para testar dois onion services, quadros nas duas direções, recusa de downgrade SOCKS, inicialização, remoção seletiva, identidade persistente e falha durante a recarga. Também verifica validação de segredo legado divergente, sem modificar a origem, e remoção de arquivos temporários órfãos sem seguir links. O tempo depende da rede Tor e pode ser de vários minutos. Use `ARTI_QUICK=1` para executar a validação de legados, encerramento de subprocessos ao interromper o worker e revalidação sem trocar identidades; essa opção ainda precisa inicializar Arti na rede, mas não espera uma conexão onion. `ARTI_TEST_ONLY=1` executa só as verificações sem rede; `ARTI_FAILURE_ONLY=1` exercita também falhas de processo e recuperação. O teste host usa adaptadores simulados para APIs Android e não substitui o ensaio no S20 FE.
