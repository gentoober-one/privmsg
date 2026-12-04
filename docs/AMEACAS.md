# Modelo de ameaças — rascunho v1

Este documento descreve os objetivos e limites de projeto, não uma auditoria ou uma afirmação de que cada proteção já esteja implementada. A implementação e os testes efetivos devem ser conferidos no README e no relatório de testes.

## Protegemos contra

Um observador de rede, um intermediário e outros contatos não devem conseguir ler ou alterar o conteúdo de mensagens aceitas. Tor oculta o endereço IP do par e o GnuPG cifra e assina mensagens. Os aplicativos devem fixar a identidade e exigir comparação independente antes de liberar mensagens. Cada relação tem uma chave OpenPGP e um serviço onion próprios, para que dois contatos não recebam o mesmo identificador criptográfico ou endereço. Isso reduz, mas não elimina, a vinculação entre relações. Um convite é segredo: quem o obtém pode tentar se apresentar como destinatário; a comparação independente das duas fingerprints é obrigatória.

Um usuário local sem acesso à conta, ou alguém que copie arquivos do aplicativo, não deve encontrar texto de mensagens em arquivos de fila, logs ou temporários. O conteúdo e metadados armazenados dependem dos mecanismos de armazenamento realmente oferecidos e da proteção do dispositivo. Permissões Unix sozinhas não protegem de acesso pela mesma conta, root, malware, cópias de segurança, memória, swap ou instantâneos do sistema de arquivos. Apagar um arquivo não assegura sua eliminação física em SSD, backups ou journaling. Não usar dados reais em um protótipo que ainda não tenha proteção local verificada.

## Não protegemos contra

Dispositivo ou conta comprometidos podem expor mensagens, chaves, metadados, tela e senhas. Um adversário que observe simultaneamente partes suficientes da rede pode correlacionar horários e volumes mesmo usando Tor. Operadores dos próprios dispositivos e destinatários podem copiar mensagens. As assinaturas OpenPGP podem demonstrar autoria a terceiros; não oferecem negação plausível. O OpenPGP convencional, com chaves estáticas, não fornece sigilo futuro: o comprometimento posterior da chave de decriptação pode revelar ciphertexts antigos capturados. Este projeto não substitui avaliação independente de segurança.

## Operação segura pretendida

Somente serviços onion v3 para relações Tor; nomes onion entregues diretamente ao SOCKS do Tor, sem resolução local, fallback de IP, descoberta ou servidores de chaves. O serviço escuta apenas em loopback. Sem carregamento de URLs, telemetria ou indicadores de digitação. Confirmações de leitura enviam ao contato informação sobre a exibição de mensagens na tela; não comprovam atenção humana e criam metadados de atividade. Convites devem ser transmitidos por canal privado e conferidos por canal independente. Ao bloquear, suspender entrada e saída e invalidar convites; ao encerrar, remover a relação e parar seu serviço onion. Após perda de aparelho, pedir aos contatos que encerrem a relação anterior e criar nova relação, chaves e serviço; não alegar que a chave antiga foi apagada do aparelho perdido. Revogação, se suportada, não substitui esse aviso fora de banda.
