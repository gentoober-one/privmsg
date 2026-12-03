# Limites de serviços onion no Android

O aplicativo Android usa Arti 2.9.0; opções `torrc` do C Tor não configuram esse processo. Para cada serviço, o TOML gerado define `max_concurrent_streams_per_circuit = 8`: o Arti encerra o circuito de rendezvous se o par exceder oito streams simultâneos. Esse teto por circuito complementa o limite local de oito conexões por relação e dezesseis no processo; ele não impede que um cliente abra mais de um circuito.

O TOML também solicita ao ponto de introdução `rate_limit_at_intro = [25, 200]`: 25 introduções por segundo e rajada de 200. Conforme a configuração de exemplo do Arti 2.9.0, o próprio Arti não impõe essa taxa; ela depende do ponto de introdução. Isso não impede um contato com o endereço ou convite de tentar ocupar os recursos do serviço. Os valores são deliberadamente conservadores quanto à compatibilidade, não uma medição de resistência a ataques.

A configuração de exemplo do Arti descreve `enable_pow`, mas o binário ARM64 distribuído nesta árvore foi construído sem a feature `hs-pow-full`. Ativá-la apenas no TOML faria a configuração falhar. Não há, portanto, defesa de proof of work ativada por esta mudança. O `SafeSocks` é uma opção do C Tor e não foi simplesmente transposto para Arti: as conexões deste aplicativo continuam exigindo nomes onion v3 e passam o nome ao proxy SOCKS local, sem resolução DNS do destino no código do aplicativo. Isso não prova a ausência de qualquer vazamento no sistema inteiro.

Convites, joins e transporte compartilham a mesma validação de endereço onion v3. Se o fornecedor criptográfico da plataforma oferecer `SHA3-256`, a verificação também compara o checksum definido pela [especificação Tor](https://spec.torproject.org/rend-spec/encoding-onion-addresses.html). Android não garante esse algoritmo em todos os aparelhos e versões aceitos, inclusive Android 10/API 29: quando ele não está disponível, o aplicativo valida apenas formato e versão antes de encaminhar ao Tor, que ainda verifica o checksum. Portanto a rejeição antecipada de um checksum incorreto não é garantida nesse caso. `tests/onion_address/run.sh` testa os vetores oficiais, alterações e o fallback com fornecedor ausente.

Para verificar o TOML emitido para duas relações com um executável Arti 2.9.0 de Linux compilado com suporte a serviços onion, execute:

```sh
ARTI_BIN=/caminho/absoluto/para/arti ./tests/arti_config/run.sh
```

O teste inspeciona o TOML produzido pelo `ArtiBackend`, gera uma identidade de teste e inicia o proxy Arti com ele. Ele verifica aceitação e inicialização da configuração; não prova a aplicação da taxa por pontos de introdução, a resistência a DoS ou o funcionamento da variante ARM64 no Android. A integração no Galaxy e o tráfego real têm testes próprios.

## Autorização experimental de cliente

A compilação de desenvolvimento habilita `restricted-discovery` do Arti para relações v2. O serviço recebe apenas a chave pública X25519 de seu par antes de publicar o onion; a chave privada para consultar o serviço do contato é recebida em uma mensagem assinada e cifrada, ou no convite privado assinado. As relações v1 existentes continuam com a configuração anterior. O convite v2 precisa continuar privado: quem obtiver sua credencial pode tentar acessar o serviço, e a autorização onion não substitui a confirmação bilateral das fingerprints nem a validação do protocolo.

O helper `tools/onion-auth` gera pares com a biblioteca `x25519-dalek` e envia os 64 bytes apenas pelo pipe ao processo do aplicativo, sem parâmetros de linha de comando. O estado durável é cifrado pelo Android Keystore. Porém, a interface de chaveiros C Tor do Arti CLI requer um arquivo regular `.auth_private` durante a operação: o aplicativo o grava em um diretório privado 0700, com modo 0600, e o remove ao encerrar a relação ou quando reinicia após uma queda. Se o processo cair, o arquivo permanece até a próxima inicialização bem-sucedida; a exclusão não garante apagar blocos de memória flash. O arquivo operacional não recebe a proteção criptográfica adicional do estado Keystore e sua existência é uma limitação da integração atual.

Os testes abaixo usam chaves e processos sintéticos. O primeiro também simula uma queda abrupta e verifica a limpeza na inicialização seguinte. O segundo cria serviços onion reais e compara Arti e C Tor nos dois sentidos; precisa do pacote Python `cryptography`, do C Tor e de uma conexão à rede Tor. Nenhuma chave ou convite real é usado.

```sh
ONION_AUTH_HOST_BIN=/caminho/absoluto/para/helper-linux ./tests/arti_auth/run.sh
python3 tests/arti_auth/tor_cross.py --arti /caminho/absoluto/para/arti-com-restricted-discovery
```

Esses testes não provam o apagamento físico de segredos, proteção contra um aparelho comprometido ou revogação imediata de circuitos já estabelecidos. A versão v2 permanece experimental até a prova de interoperabilidade entre o APK ARM64 e o par Linux, com reinício e contatos anteriores preservados.
