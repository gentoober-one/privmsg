# Testes host de leitura QR

Execute `./tests/qr_scanner/run.sh`. O teste gera convites v1, v2 e v3 reais com GnuPG e identidades sintéticas; transportes Tor e Nostr são simulados. Confere a recuperação exata dos bytes do convite nos quatro giros, cópia do plano Y com diferentes espaçamentos, rejeição de QR que não é convite e imagem sem QR. Não testa câmera física ou rede real. O chaveiro temporário é removido ao terminar.
