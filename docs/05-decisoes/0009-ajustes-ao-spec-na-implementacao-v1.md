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

## Alternativas rejeitadas
- Manter 5 min de histórico: esconde os autocarros mais atrasados, que são os que o passageiro mais procura.
- Contar feed vazio como silêncio: geraria falsos alarmes todas as noites.
- Incluir `sources` nas sondas: um feed externo parado reiniciaria uma aplicação saudável.
- Bloquear o publicador quando o cliente SSE é lento: um cliente mau pararia toda a ingestão.

## Consequências
- O spec deve ser lido em conjunto com esta ADR. Onde divergem, vale a ADR.
- O alerta de fonte parada vem do health `sources` e da métrica `emlinha.source.last_position_age_seconds`, nunca da liveness.
- Rever o ponto 1 se aparecerem viagens que ficam abertas mais de 60 min de atraso.

## Riscos conhecidos
- **Janela de 120 s e a Carris Metropolitana.** As posições chegam com 65 a 90 s de idade na origem. Com a janela de 120 s (`MAX_AGE` do validador, `STALE_AFTER` do registo, frescura das chegadas) há cintilação no mapa, oscilação entre `LIVE` e `SCHEDULED` e possivelmente um `DOWN` falso do health `sources`. Correção proposta: janela por fonte (`config.maxPositionAgeSeconds`, por omissão 120) nos três sítios, com ADR própria porque altera a regra do spec.
