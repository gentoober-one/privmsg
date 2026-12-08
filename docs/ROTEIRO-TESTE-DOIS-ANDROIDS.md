# Roteiro manual — PRIVMSG em dois Androids

**Estado: pendente de teste físico.** Este documento é um roteiro para os testadores; os campos abaixo ainda não são resultados. A queixa de áudios que permanecem pendentes não está considerada resolvida pelos testes automatizados.

## Antes de começar

- Use dois celulares Android, chamados **A** e **B**, com internet e a mesma versão do PRIVMSG. A versão de referência publicada é **0.7.9-experimental**; confira em **Configurações do Android → Apps → Privmsg**. Se usarem outro APK, registrem sua versão nos dois aparelhos.
- Usem apelidos, textos, gravações e arquivos **fictícios**, sem dados pessoais. O teste usa relações novas: preservem contatos e conversas existentes e não apaguem dados do aplicativo.
- Criem **uma relação Tor e outra Nostr**: o transporte é escolhido ao criar a relação e não pode ser trocado em uma conversa já criada. Para a etapa principal, deixem os dois aplicativos abertos e conectados.
- Compartilhem convites apenas entre os dois testadores. Não incluam o conteúdo do convite, o QR, fingerprints completas, chaves, mensagens reais, áudios ou endereços IP no relatório. Não confirmem fingerprints automaticamente: comparem-nas presencialmente ou por outro canal independente.
- Registrem duração e estados observados. Para diagnóstico, aguardem até cinco minutos nas etapas de entrega e anotem a situação; esse tempo **não é uma garantia nem um prazo máximo do aplicativo**. Se não concluir, marquem **Falhou** ou **Inconclusivo** conforme o que foi observado, sem afirmar que foi entregue.
- Em cada linha, usem **Passou / Falhou / Não testado / Inconclusivo** e preencham “Observado” com tempo, estado exibido e erro genérico, sem segredos. Se necessário, anexem somente capturas de dados fictícios, com consentimento de ambos.

### Registro do ensaio

| Campo | Preencher |
|---|---|
| Data e hora | ______________________________ |
| Responsáveis pelo ensaio | ______________________________ |
| Aparelho A: modelo e Android | ______________________________ |
| Aparelho B: modelo e Android | ______________________________ |
| Versão do PRIVMSG em A / B | ______________________________ / ______________________________ |
| APK utilizado e origem | ______________________________ |
| Rede de A / B: Wi-Fi ou móvel | ______________________________ / ______________________________ |
| Notificações e conexão em segundo plano: ativadas em A / B? | ______________________________ / ______________________________ |

## 1. Criar relações e confirmar identidade

Para cada modo, comecem com um convite novo. Não reutilizem uma relação Tor para o ensaio Nostr.

1. Em A, se necessário, criem um perfil. Toquem em **+ → Criar convite**; preencham **Nome do chat** e **Apelido** com valores fictícios. Selecionem **Tor (padrão)** para a primeira relação e criem o convite.
2. Em A, escolham **Mostrar QR**. Em B, abram **+ → Aceitar convite → Escanear QR**, permitam a câmera e apontem para o QR de A. Confiram que o campo foi preenchido; em B informem um apelido fictício e aceitem. Se o app informar que o convite não cabe em um único QR, registrem o resultado como indisponível e usem **Copiar** ou **Compartilhar** por canal privado para continuar, sem salvar o convite no relatório.
3. Aguardem o aceite chegar. Nos dois aparelhos, toquem em **Verificar / Comparar fingerprints**. Confirmem que a fingerprint “sua” de A é igual à fingerprint do contato em B, e vice-versa. Só então confirmem nos dois aparelhos. A simples leitura do QR do convite **não substitui** essa comparação.
4. Repitam com um convite novo selecionando **Nostr**. Leiam o aviso sobre o relay e confirmem a escolha em B. O relay pode observar IP e metadados e pode guardar cópias; o teste não comprova sua exclusão.

| Caso | Resultado esperado | Resultado | Observado / tempo |
|---|---|---|---|
| 1.1 Tor: criar e aceitar relação | Convite aceito; os dois lados chegam à comparação de fingerprints. | __________ | ______________________________ |
| 1.2 QR físico Tor | Câmera de B lê o QR de A e preenche o convite; ou registra indisponibilidade do QR sem impedir cópia. | __________ | ______________________________ |
| 1.3 Tor: comparar e confirmar | As duas comparações coincidem; após as duas confirmações a conversa é liberada. | __________ | ______________________________ |
| 1.4 Nostr: criar, aceitar e verificar | Aviso do relay é apresentado; após comparação bilateral, conversa é liberada. | __________ | ______________________________ |
| 1.5 Uso repetido no mesmo B | Tentar aceitar novamente o convite já adicionado apresenta mensagem específica, sem criar outra conversa. | __________ | ______________________________ |

## 2. Texto, fila, resposta, edição e vistos

Em cada relação, mantenham A e B abertos, enviem uma frase fictícia de A para B e outra de B para A. Anotem o momento de envio e o de chegada. Um **✓** indica que o aplicativo destinatário validou e guardou; **✓✓** indica que a mensagem apareceu na área visível de uma conversa ativa, não que a pessoa leu ou entendeu. Os dois aplicativos precisam ser compatíveis para confirmação de leitura e edição.

Com a conversa de B fora da tela, A envia um texto. Depois, B abre a conversa e deixa a mensagem visível: comparem os vistos antes e depois. Segurem uma mensagem, escolham **Responder**, enviem a resposta e confiram a referência. Em A, segurem um texto enviado por A, escolham **Editar**, alterem a frase e salvem; confirmem em B o texto novo com **Editada**. Após B visualizar a nova versão, observem os vistos de A.

| Caso | Resultado esperado | Resultado | Observado / tempo |
|---|---|---|---|
| 2.1 Tor: texto A → B e B → A | As duas frases chegam sem duplicatas e recebem confirmação. | __________ | ______________________________ |
| 2.2 Nostr: texto A → B e B → A | As duas frases chegam sem duplicatas e recebem confirmação. | __________ | ______________________________ |
| 2.3 Vistos | Entrega gera ✓; exposição da mensagem na conversa ativa do destino gera ✓✓. Sem abrir a conversa, não presumir leitura. | __________ | ______________________________ |
| 2.4 Responder | A resposta mostra referência à mensagem escolhida. | __________ | ______________________________ |
| 2.5 Editar | O texto editado chega ao outro lado e aparece como **Editada**; nova versão só recebe leitura depois de exibida. | __________ | ______________________________ |
| 2.6 Arquivo pequeno | A envia um arquivo fictício pequeno; B o recebe e, se escolher salvar, consegue abrir a cópia. | __________ | ______________________________ |

## 3. Áudios — prioridade do ensaio

**Não presumam que o problema anterior foi corrigido.** Em cada envio, anotem modo, direção, duração, horário inicial e final, progresso exibido (por exemplo, `0 de 2 partes confirmadas`), se o destinatário estava aberto, resultado e texto exato de erro quando houver. Se aparecer apenas **Aguardando conexão**, anotem exatamente isso; esse estado, sozinho, não identifica a causa.

### Como gravar e verificar

1. Abram a conversa escolhida nos dois aparelhos. No remetente, toquem em **+ → Gravar áudio** e permitam o microfone se solicitado.
2. Para voz normal, deixem **Voz distorcida** desmarcada. Para a variante, marquem-na antes de iniciar. Toquem em **Iniciar**, gravem uma frase fictícia, toquem em **Parar**, ouçam a prévia se desejarem e toquem em **Enviar**.
3. Usem uma gravação **curta de 3 a 5 segundos** e uma **longa de 60 a 90 segundos**, sempre abaixo do limite de dois minutos. A voz distorcida é mais grave e lenta; ela **não garante anonimato**.
4. No remetente, acompanhem o progresso e a confirmação. No destinatário, observem se o balão aparece. Ele só aparece após o recebimento completo do áudio. Toquem em **▶**, pausem e retomem; confirmem se é audível do começo ao fim dentro do PRIVMSG, sem procurar arquivo em Downloads.
5. Repitam cada caso no sentido inverso. Quando o teste ficar pendente, registrem também se o texto de controle da etapa 2 chegou na mesma relação. Não compartilhem a gravação no relatório.

| Caso | Passos | Resultado esperado | Resultado | Observado: duração / progresso / tempo / erro |
|---|---|---|---|---|
| 3.1 Tor A → B | Áudio curto, voz normal. | B recebe e reproduz; A obtém confirmação. | __________ | ______________________________ |
| 3.2 Tor B → A | Áudio curto, voz normal. | A recebe e reproduz; B obtém confirmação. | __________ | ______________________________ |
| 3.3 Tor A → B | Áudio longo, voz normal. | Todas as partes são confirmadas e B reproduz o áudio completo. | __________ | ______________________________ |
| 3.4 Tor B → A | Áudio longo, voz normal. | Todas as partes são confirmadas e A reproduz o áudio completo. | __________ | ______________________________ |
| 3.5 Tor A → B | Gravação com voz distorcida. | B recebe e reproduz a voz grave; A obtém confirmação. | __________ | ______________________________ |
| 3.6 Tor B → A | Gravação com voz distorcida. | A recebe e reproduz a voz grave; B obtém confirmação. | __________ | ______________________________ |
| 3.7 Nostr A → B | Áudio curto, voz normal. | B recebe e reproduz; A obtém confirmação. | __________ | ______________________________ |
| 3.8 Nostr B → A | Áudio curto, voz normal. | A recebe e reproduz; B obtém confirmação. | __________ | ______________________________ |
| 3.9 Nostr A → B | Áudio longo, voz normal. | Todas as partes são confirmadas e B reproduz o áudio completo. | __________ | ______________________________ |
| 3.10 Nostr B → A | Áudio longo, voz normal. | Todas as partes são confirmadas e A reproduz o áudio completo. | __________ | ______________________________ |
| 3.11 Nostr A → B | Gravação com voz distorcida. | B recebe e reproduz a voz grave; A obtém confirmação. | __________ | ______________________________ |
| 3.12 Nostr B → A | Gravação com voz distorcida. | A recebe e reproduz a voz grave; B obtém confirmação. | __________ | ______________________________ |
| 3.13 Visual e controles | Em cada aparelho, observem e ouçam um áudio recebido e um enviado. | Balão possui play/pausa e representação visual; não exige baixar arquivo nem exibe uma coluna de botões. | __________ | ______________________________ |

As barras representam amostras das gravações WAV geradas pelo app. Um áudio de formato não analisado pode mostrar linha neutra; a reprodução depende dos codecs do Android. Ao segurar o balão, devem estar disponíveis as ações aplicáveis, como responder e salvar ou excluir.

## 4. Interrupção e retomada

Executem primeiro em uma relação de teste já verificada. Não desinstalem o aplicativo, não limpem seus dados e não encerrem relações reais.

1. Em B, coloquem temporariamente o aparelho sem internet. Em A, enviem um texto e um áudio curto fictícios; anotem seus estados e a hora.
2. Preparem um cronômetro. Ao religar a internet em B, iniciem-no e anotem esse instante como **T0**. Abram ambos os aplicativos e registrem, separadamente, quando B voltar a ter conectividade, quando o app mostrar uma nova tentativa ou progresso nas partes (se visível), quando o áudio aparecer e quando A receber a confirmação de entrega. Se algum desses eventos não for observável pela interface, anotem **não observável**; não deduzam que o destinatário estava offline apenas pela ausência de recibo. Aguardem pelo menos cinco minutos e, caso ainda esteja pendente, registrem o tempo e o estado sem presumir perda definitiva.
3. Em B, confiram que o áudio aparece **uma única vez**, reproduzam-no do início ao fim no PRIVMSG e, depois de fechar e reabrir o aplicativo normalmente, confiram novamente que não surgiu uma duplicata. Em A, registrem o instante do ✓ e o número de partes confirmadas, quando exibido.
4. Em ambos, ativem **⋮ → Ativar conexão em segundo plano** e permitam as notificações. Com o destino fora da conversa ou com a tela fechada, enviem uma nova mensagem de teste; observem se há aviso genérico sem conteúdo e se a entrega ocorre ao voltar ao app. Repitam com os papéis invertidos. O Android pode interromper a conexão em segundo plano, portanto registrem exatamente o que aconteceu, sem presumir funcionamento garantido.
5. Fechem e reabram normalmente os aplicativos; verifiquem histórico, reprodução e ausência de duplicatas. Não usem “limpar dados”, desinstalação ou reinicialização forçada como atalho.

| Caso | Resultado esperado | Resultado | Observado / tempo / estado |
|---|---|---|---|
| 4.1 Destino sem internet | Remetente mantém itens pendentes, sem marcar como entregue. | __________ | ______________________________ |
| 4.2 Retomada Tor | Após reconexão, itens são reenviados; confirmação só após persistência e sem duplicatas. | __________ | ______________________________ |
| 4.3 Retomada Nostr | Após reconexão, itens são reenviados; confirmação só após persistência e sem duplicatas. | __________ | ______________________________ |
| 4.4 Segundo plano e notificações | Registrar se conexão e aviso genérico funcionaram em cada aparelho; não presumir garantia do Android. | __________ | ______________________________ |
| 4.5 Reabrir aplicativos | Mensagens e áudio concluídos permanecem acessíveis e não aparecem duplicados. | __________ | ______________________________ |
| 4.6 Cronometrar retomada | Registrar T0, conectividade de B, tentativa/progresso visível, chegada do áudio e recibo em A; marcar o que não for observável. | __________ | ______________________________ |
| 4.7 Áudio único e completo | O áudio aparece uma só vez, continua único após reabrir e é reproduzido do início ao fim. | __________ | ______________________________ |

## 5. Registro de falha e conclusão

Para cada falha ou pendência, anotem: **caso**, versão em A e B, modo Tor/Nostr, sentido A→B ou B→A, duração aproximada, estado ou contador de partes, se texto chegava na mesma conversa, se ambos estavam online, rede usada e tempo aguardado. Não enviem convites, fingerprints completas, conteúdo de mensagem nem gravação.

- Casos que passaram: ______________________________________________
- Casos que falharam ou ficaram inconclusivos: __________________________
- Áudios ficaram pendentes? Modo, sentido e partes confirmadas: ___________
- As mensagens de texto chegaram na mesma relação? ____________________
- Situação final: **PENDENTE DE TESTE FÍSICO**, até o preenchimento e a avaliação dos resultados por quem executou os ensaios.

## Caixa postal Nostr de texto — NÃO EXECUTADO em dois Androids

Use dois perfis descartáveis. Cada aparelho precisa de um túnel próprio em loopback para o mesmo relay de teste. Informe a porta local em Configurações nos dois aparelhos **antes** de criar uma relação Nostr. O túnel precisa voltar a funcionar após cada troca de rede. Para o teste de tela bloqueada, autorize as notificações do pacote de teste. Use textos sintéticos numerados. Registre horários e quantidades, sem copiar convites, identificadores, chaves ou conteúdo.

| Passo | Resultado esperado | Observado / horários |
|---|---|---|
| A cria o convite Nostr, B aceita e ambos comparam as fingerprints por outro canal e confirmam. | A e B mostram “Nostr · Caixa postal de texto”. | ____ |
| Coloque B em modo avião. A envia um texto e espera o relay confirmar. Encerre o processo de A. | Primeiro “Na fila”, depois “Aguardando destinatário”. Nenhum ✓. | ____ |
| Religue a rede e o túnel de B sem abrir a conversa. Depois, reabra A. | B recebe uma única cópia. A recebe ✓, inclusive se esteve fechado durante a entrega. | ____ |
| Deixe outro texto fora da área visível. Abra a conversa, depois role até ele. | ✓ persiste enquanto o texto está fora da tela. ✓✓ após a exibição. | ____ |
| Durante novo envio, alterne B entre Wi-Fi e dados. Registre reconexão, retorno do túnel, entrega e exibição. | A fila retoma, a mensagem aparece uma única vez e os vistos não retrocedem. | ____ |
| Com a tela de B bloqueada, envie outro texto. Confira a tela bloqueada e, depois, a área de notificações desbloqueada. | Pode haver atraso do Android. Nenhum dado da relação na tela bloqueada. Quando permitida, a notificação diz “Nova mensagem”. Só abrir e exibir o texto produz ✓✓. | ____ |
| Interrompa o relay com uma mensagem pendente e depois restabeleça. Use “Reenviar” no mesmo balão. | O histórico conserva o texto. B vê uma cópia, mesmo após reinício dos apps. | ____ |
| Desative o campo de caixa postal em um dos lados e reabra a conversa. Reponha o mesmo endereço. | A caixa postal pausa sem enviar texto pelo relay antigo. Com o endpoint restabelecido, a fila retoma. | ____ |
| Repita com um lado sem capacidade (versão anterior a `mailbox-files:v1`), uma conversa Tor e um áudio sintético. | Relações antigas mantêm o transporte original. Para o lado sem capacidade, áudio e anexos usam a entrega ao vivo e o balão avisa que a entrega exige os dois online. | ____ |

## Caixa postal: áudios e arquivos — NÃO EXECUTADO em dois Androids

Validado no host (relay local, `PRIVMSG_MAILBOX_FILES_ONLY=1 ./tests/backend/run.sh`) e, em um único S20 FE, a selagem ARM64 de uma parte de 16 KiB (`tests/mailbox_device/run.py`). Os passos abaixo dependem de dois aparelhos. Use o pacote **Privmsg Laboratório**, perfis descartáveis, um arquivo sintético de 1 a 8 MiB e áudios sintéticos. Antes, anote o SHA-256 do arquivo no aparelho de origem (por exemplo, com um app de hash local).

| Passo | Resultado esperado | Observado / horários |
|---|---|---|
| B em modo avião. A grava um áudio normal, um distorcido e envia um arquivo de ~3 MiB. | “Enviando ao relay: x de N partes” avança; ao final, “Aguardando destinatário”. Nenhum ✓. | ____ |
| No meio do envio, desligue a rede de A por 30 s e religue. | A contagem não volta a zero; só as partes faltantes são enviadas. | ____ |
| Com tudo guardado, encerre o processo de A (forçar parada). Religue B sem abrir o app. | B recebe sozinho (pode demorar, sem push); notificação genérica “Nova mensagem”. | ____ |
| Toque na notificação em B. | Abre direto a conversa com A. Com mensagens de duas conversas, abre a lista. | ____ |
| Em B, ouça os dois áudios inteiros e salve o arquivo; compare o SHA-256. | Áudios completos; hash idêntico; cada item aparece uma vez. | ____ |
| Reabra A. | Os três itens passam a ✓; ✓✓ só depois de aparecerem na conversa aberta de B (sem exigir ouvir/abrir). | ____ |
| Repita B → A trocando B entre Wi-Fi e dados e com a tela bloqueada. | Retoma sem duplicar; tela bloqueada sem prévia. | ____ |
| Envie um arquivo e não deixe B sincronizar por mais de 7 dias (ou use o relay com retenção curta). | A mostra “Prazo de entrega expirado · toque e segure para reenviar”; o reenvio entrega. | ____ |
| Tente um arquivo de mais de 8 MiB. | Aviso “Arquivo acima de 8 MiB não cabe na caixa postal”, nada é enviado. | ____ |
| Crie um convite, abra o QR, feche sem escanear. Abra a conversa pendente e toque em “Ver convite”. | O mesmo convite reaparece (QR, copiar, compartilhar) até ser aceito; depois o botão some. | ____ |

## Relatos de envio, áudio e convite — NÃO EXECUTADO em dois Androids

Use perfis e mensagens descartáveis. Anote o modelo, a versão do Android e do PrivMsg, o transporte de cada conversa e, para caixa postal, se os túneis e o relay estão disponíveis. Não registre textos, convites, fingerprints ou chaves.

| Passo | Resultado esperado | Observado e tempo |
| --- | --- | --- |
| Com a rede indisponível, crie um convite Tor novo e outro Nostr em perfis descartáveis. Cronometre até aparecer o convite. | O convite é criado a partir da identidade local. A conexão é retomada em segundo plano. Caso outra inicialização Tor já esteja em curso, a criação pode aguardar. | ______ |
| Restabeleça a conexão, aceite cada convite em B, compare as fingerprints por outro canal e confirme nos dois lados. | A confirmação bilateral libera a conversa. | ______ |
| Em uma conversa ativa, pressione enviar e cronometre até o texto aparecer. Anote o estado inicial e o tempo até o recibo. | O texto aparece após ser salvo. A ausência de recibo conserva um estado pendente e não é exibida como entrega. | ______ |
| Envie áudio normal e distorcido nos dois sentidos. Em cada destinatário, toque em reproduzir e escute até o fim. | O áudio aparece uma vez e pode ser reproduzido por completo no próprio app. | ______ |
| Repita após alternar entre Wi-Fi e dados e depois de fechar e reabrir os apps. | Os itens pendentes retomam conforme o transporte disponível, sem duplicação. Os áudios recebidos permanecem reproduzíveis. | ______ |
| Se um item permanecer na fila, registre se o relay e os dois aparelhos estavam disponíveis, tempo decorrido, estado e contador de partes. | Os dados permitem distinguir envio pendente, falta de recibo e falha de reprodução. | ______ |

Esses passos dependem de teste físico. Os ensaios automatizados usam mensagens e áudio sintéticos e não estabelecem a causa dos relatos em aparelhos reais.
