---
tipo: adr
numero: 0009
estado: aceite
data: 2026-12-15
tags: [adr, backend]
---

# ADR 0009: Ajustes ao spec durante a implementação da v1

## Contexto
O spec do backend v1 ([[2026-12-15-em-linha-v1-design]]) foi escrito antes do código. Ao implementar e testar contra dados reais (amostra gravada da Carris Metropolitana), alguns pontos mostraram-se errados ou incompletos. Esta ADR regista cada desvio e a razão, para o spec e o código não divergirem em silêncio.

## Decisão
Ficam em vigor estes desvios:

1. **Chegadas olham 60 min para trás, não 5.** Um autocarro atrasado continua na paragem à espera de passar. Com 5 min, um atraso maior fazia a chegada desaparecer da lista antes de o autocarro chegar.
2. **Feed GTFS-RT vazio com cabeçalho recente conta como fonte viva.** Sem veículos em serviço (por exemplo, de noite) o feed está vivo. Um feed com todas as posições rejeitadas, ou com cabeçalho antigo, conta como silencioso: é um feed congelado ou avariado.
3. **A saúde das fontes monitoriza só `GTFS_RT` e `FLEET_GPS`, e fica fora das sondas de liveness e readiness.** App do motorista e do passageiro só reportam quando há alguém na rua, por isso o silêncio é normal. Um upstream calado nunca pode levar a aplicação a ser reiniciada: o healthcheck do contentor usa `/actuator/health/liveness`.
4. **Contrato da API.** Os campos nulos são omitidos (`@JsonInclude(NON_NULL)` nos modelos gerados), `Vehicle.confidence` é um número entre 0 e 1 (não um rótulo) e `/journeys?to` é opcional (sem destino devolve as próximas partidas).
5. **Só `InvalidRequestException` mapeia para 400.** Outras `IllegalArgumentException` são erros internos e dão 500; assim um bug nosso não passa por erro do cliente.
6. **A concorrência dos lotes ao vivo é limitada por um semáforo de 8 dentro do listener**, não pelo limite global do executor, que é partilhado com outros trabalhos assíncronos. O pool de ligações (10) fica acima deste limite.
7. **O hub SSE nunca bloqueia quem publica.** Cada subscrição tem uma fila de saída de 256 eventos; um cliente lento é largado. Quando um veículo sai de um stream é enviado um evento de remoção, e a última atualização retida (aresta final da limitação por veículo) é entregue no `ping`.
8. **Chegada sem atraso conhecido é `SCHEDULED`, não `LIVE`.** Se o veículo da viagem não tem atraso (ainda sem progresso na rota, ou fora dela), a chegada mostra a hora do horário com `live = false` e sem atraso. Antes era marcada `LIVE` com a hora do horário, o que apresentava como tempo real uma hora que não tem informação nenhuma do veículo. Mantém-se a exclusão das paragens que o veículo já passou, quando o progresso é conhecido. *Reverte o comportamento inicial, fixado por um teste.*
9. **O destino de uma chegada prefere o `headsign` e cai para o nome da última paragem.** Antes era o contrário. O `headsign` é o que está no letreiro do autocarro e o que o passageiro procura; fica consistente com as viagens (`/journeys` sem `to`). *Reverte a ordem inicial.*
10. **O registo de eventos do Modulith só guarda `@ApplicationModuleListener`.** `spring.modulith.events.registry-trigger-annotation` aponta para essa anotação e `completion-mode` é `delete`. Os listeners efémeros (posições, estimativas, saúde) são `@TransactionalEventListener` simples: gravar uma linha por lote era escrita sem valor (um lote perdido não se repete, o seguinte traz posições mais frescas) e a tabela `event_publication` crescia sem limite. Só o consumidor de `NetworkVersionActivated` é durável. As publicações falhadas ficam e são apagadas ao fim de 7 dias pela manutenção diária (`PartitionMaintenance`). *Reverte a decisão inicial de rastrear todos os listeners transacionais.*
11. **Autocarro adiantado no terminal nunca tem atraso negativo.** Antes da primeira paragem o horário fica preso à primeira partida; um autocarro à espera 10 min no terminal teria atraso de −600 s e as chegadas seguintes seriam deslocadas para o passado e descartadas. Enquanto o progresso for menor ou igual ao da primeira paragem, `atraso = max(0, atraso)`.

## Alternativas rejeitadas
- Manter 5 min de histórico: esconde os autocarros mais atrasados, que são os que o passageiro mais procura.
- Contar feed vazio como silêncio: geraria falsos alarmes todas as noites.
- Incluir `sources` nas sondas: um feed externo parado reiniciaria uma aplicação saudável.
- Bloquear o publicador quando o cliente SSE é lento: um cliente mau pararia toda a ingestão.
- Manter `completion-mode: update` e limpar só as concluídas: o problema é gravar para os listeners efémeros, não apagar depois.
- Deixar o atraso negativo no terminal: faz desaparecer do quadro exatamente o autocarro que está à espera de partir.

## Consequências
- O spec deve ser lido em conjunto com esta ADR. Onde divergem, vale a ADR.
- O alerta de fonte parada vem do health `sources` e da métrica `emlinha.source.last_position_age_seconds`, nunca da liveness.
- Rever o ponto 1 se aparecerem viagens que ficam abertas mais de 60 min de atraso.

## Riscos conhecidos
- **Janela de 120 s e a Carris Metropolitana.** As posições chegam com 65 a 90 s de idade na origem. Com a janela de 120 s (`MAX_AGE` do validador, `STALE_AFTER` do registo, frescura das chegadas) há cintilação no mapa, oscilação entre `LIVE` e `SCHEDULED` e possivelmente um `DOWN` falso do health `sources`. Correção proposta: janela por fonte (`config.maxPositionAgeSeconds`, por omissão 120) nos três sítios, com ADR própria porque altera a regra do spec.
