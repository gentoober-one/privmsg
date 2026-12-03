# Inventário de dependências do Arti no Android

O executável Android experimental usa o pacote oficial `arti` 2.9.0 do crates.io. O arquivo-fonte `arti-2.9.0.crate` é fixado por SHA-256 `b82ab0706dc491be86057cea8831ac6ad373654cee6647399a4fa0c58d96fd5a`; seu `Cargo.lock` fixa as versões e os hashes das dependências do Cargo. A compilação ARM64 usa as features `tokio,rustls-ring,static-sqlite,onion-service-client,onion-service-service,onion-service-cli-extra,vanguards,harden,restricted-discovery`, com features padrão desligadas. O projeto Arti informa `MIT OR Apache-2.0`; as cópias desses dois textos em `tools/licenses/arti/` foram obtidas da tag oficial [`arti-v2.9.0`](https://gitlab.torproject.org/tpo/core/arti/-/tree/arti-v2.9.0).

## Gerar o inventário

Após compilar o Arti e baixar suas dependências, rode com Python 3.11 ou posterior e o mesmo `CARGO_HOME` e toolchain usados no build. O comando não faz acesso à rede e exige todas as fontes do grafo no cache:

```sh
python3 tools/arti-license-inventory.py \
  --cargo /caminho/para/cargo \
  --manifest /caminho/para/arti-2.9.0/Cargo.toml \
  --crate-archive /caminho/para/arti-2.9.0.crate \
  --binary /caminho/para/arti-android-arm64 \
  --output /diretorio/privado/para-o-inventario
```

O script executa `cargo tree --locked --offline --target aarch64-linux-android --edges normal,build` com as features acima, registra as licenças declaradas e os checksums do `Cargo.lock`, coleta arquivos com nomes de licença, copyright e avisos sem seguir links simbólicos, e inclui os textos upstream do Arti. A saída contém `dependencias.tsv`, `pendencias.tsv`, `avisos-fontes.tar.gz` e hashes do `Cargo.lock`, do crate de origem e do executável informado. Os arquivos de saída são reprodutíveis para o mesmo grafo e conteúdo; a compilação binária não é declarada reprodutível byte a byte.

Na primeira execução com o toolchain de teste, o grafo incluiu 423 pacotes e 716 arquivos de avisos. Em 57 pacotes não foi encontrado arquivo nomeado como licença, copyright ou aviso no arquivo-fonte disponível; alguns pacotes do próprio Arti se referem às licenças no repositório principal. Esses itens são listados em [licencas-arti-pendentes.tsv](licencas-arti-pendentes.tsv) para conferência; o [grafo registrado](licencas-arti-dependencias.tsv) lista pacotes, licenças declaradas e checksums. Esses números dependem da versão e das features, e devem ser recalculados sempre que mudarem.

## Limites da coleta

O inventário é uma **ajuda para revisão**, não uma determinação de cumprimento de licenças. A declaração do Cargo pode oferecer licenças alternativas ou exigir mais de uma, e nomes de arquivos não identificam todos os avisos, direitos autorais, arquivos incorporados e requisitos de atribuição. A árvore inclui dependências de build, que não necessariamente são vinculadas ao executável. Ela não cobre automaticamente o compilador, componentes do NDK, pacotes fora do Cargo, nem prova que um binário fornecido por `PRIVMSG_ARTI_ANDROID_BIN` foi efetivamente compilado com esse grafo e essas features. Preserve a origem e os logs de compilação e confira as pendências antes de distribuir.

O APK inclui outros componentes, inclusive GnuPG e bibliotecas vindos do Termux: seus avisos e a questão ainda aberta da correspondência exata entre receitas e binários são tratados em [GPG-ANDROID-EXPERIMENTAL.md](../GPG-ANDROID-EXPERIMENTAL.md). Gerar a lista do Arti não resolve essas pendências.

O executável `libonion-auth.so` é um helper separado, com manifesto e `Cargo.lock` em `tools/onion-auth/`, e usa `x25519-dalek`. **O coletor de Arti acima não inventaria automaticamente o grafo desse helper**, mesmo quando alguns crates aparecem nos dois projetos. Para auxiliar a revisão, registre o grafo com `cargo tree --locked --offline --target aarch64-linux-android --edges normal,build --manifest-path tools/onion-auth/Cargo.toml --format '{p}\t{l}'`, conserve as fontes e avisos de cada dependência e confira os arquivos finais que acompanham o APK. A lista declarada pelo Cargo não substitui a análise das licenças nem identifica todos os avisos necessários. A coleta completa dos avisos do helper ainda está pendente para distribuição.

O adaptador legado `TorBackend.java`, usado nos testes de migração mas não empacotado no APK Arti, depende de reflexão para observar o encerramento de `TorService`. A dependência `tor-android` 0.4.9.17.1 permanece fixada em `build.sh`; em qualquer atualização, revise a API e rode `./tests/tor_shutdown/run.sh`, além de testar a parada no aparelho. Essa verificação de compatibilidade não comprova segurança de uma versão nova.

O executável usado no ensaio ARM64 com a feature `restricted-discovery` tem SHA-256 `373a7c0176bd648b90762022eba204c4a3754d2f7b9c12891bb6c10eb0c4d380`, igual ao `lib/arm64-v8a/libarti.so` extraído do APK de teste. Uma compilação de teste anterior, sem essa feature, tinha SHA-256 `d7266a2e67ef2c7ef40c886f167211fbf78f942a8c02a0882e845931555bed38`. Os hashes identificam bytes, mas, por si só, não demonstram sua procedência.
