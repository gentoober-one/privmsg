# Limites de serviços onion no Android

O aplicativo Android usa Arti 2.9.0; opções `torrc` do C Tor não configuram esse processo. Para cada serviço, o TOML gerado define `max_concurrent_streams_per_circuit = 8`: o Arti encerra o circuito de rendezvous se o par exceder oito streams simultâneos. Esse teto por circuito complementa o limite local de oito conexões por relação e dezesseis no processo; ele não impede que um cliente abra mais de um circuito.

O TOML também solicita ao ponto de introdução `rate_limit_at_intro = [25, 200]`: 25 introduções por segundo e rajada de 200. Conforme a configuração de exemplo do Arti 2.9.0, o próprio Arti não impõe essa taxa; ela depende do ponto de introdução. Isso não impede um contato com o endereço ou convite de tentar ocupar os recursos do serviço. Os valores são deliberadamente conservadores quanto à compatibilidade, não uma medição de resistência a ataques.

A configuração de exemplo do Arti descreve `enable_pow`, mas o binário ARM64 distribuído nesta árvore foi construído sem a feature `hs-pow-full`. Ativá-la apenas no TOML faria a configuração falhar. Não há, portanto, defesa de proof of work ativada por esta mudança. O `SafeSocks` é uma opção do C Tor e não foi simplesmente transposto para Arti: as conexões deste aplicativo continuam exigindo nomes onion v3 e passam o nome ao proxy SOCKS local, sem resolução DNS do destino no código do aplicativo. Isso não prova a ausência de qualquer vazamento no sistema inteiro.

Para verificar o TOML emitido para duas relações com um executável Arti 2.9.0 de Linux compilado com suporte a serviços onion, execute:

```sh
ARTI_BIN=/caminho/absoluto/para/arti ./tests/arti_config/run.sh
```

O teste inspeciona o TOML produzido pelo `ArtiBackend`, gera uma identidade de teste e inicia o proxy Arti com ele. Ele verifica aceitação e inicialização da configuração; não prova a aplicação da taxa por pontos de introdução, a resistência a DoS ou o funcionamento da variante ARM64 no Android. A integração no Galaxy e o tráfego real têm testes próprios.
