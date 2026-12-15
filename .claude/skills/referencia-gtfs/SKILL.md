---
name: referencia-gtfs
description: Use when working with transit data in the Em Linha project - GTFS static (stop_times, calendar, shapes, shape_dist_traveled, route_type), GTFS-Realtime (VehiclePositions, TripUpdates), the Portuguese feeds (Carris Metropolitana, MOBILIS Leiria / Rodoviária do Lis, CP), service dates, times past 24:00, vehicle freshness, public IDs, or the position ingestion contract.
---

# Referência GTFS do Em Linha

## Princípio
O GTFS genérico vem da spec (gtfs.org). **O que é específico do Em Linha vem desta skill e do vault** (`docs/`), nunca de memória: URLs, prazos e formatos abaixo foram verificados ou decididos. Se algo aqui contrariar o design aprovado (`docs/superpowers/specs/2026-12-15-em-linha-v1-design.md`), vale o design. Avise da divergência.

## Fontes portuguesas (verificado em 2026-12-15)

| Fonte | Static GTFS | Tempo real | Notas |
|---|---|---|---|
| **Carris Metropolitana** (`cm`) | `https://api.carrismetropolitana.pt/v2/gtfs` | `https://api.carrismetropolitana.pt/v2/vehicles.pb` (VehiclePositions). JSON: `/v2/vehicles` | **Não há TripUpdates.** Previsões JSON: `POST /v2/pips/estimates` (fora da v1). Sem chave, limites não documentados. O JSON traz `trip_id`, `route_id`, `stop_id`; `current_stop_sequence` **não confirmado**: inspecionar a amostra gravada em `src/test/resources/gtfs-rt/`. |
| **MOBILIS Leiria** (`mobilis`, operador RDL – Rodoviária do Lis) | Feed oficial MobilityDatabase `tld-7877` (9 linhas): `https://files.mobilitydatabase.org/tld-7877/tld-7877-202510190038/tld-7877-202510190038.zip` | **Nenhum** | **Expirado:** o calendário termina em dez/2025 e a rede foi reestruturada em 2026. Só para desenvolvimento, com `emlinha.network.dev-calendar-shift=true`. O GTFS atual tem de ser pedido à Câmara/RDL. `tld-7876` = rede regional CIM Região de Leiria (fora da v1). |
| **CP** (`cp`) | Transitland `f-eyc-cp`, descarregado à mão para `feeds/cp/gtfs.zip` | Sem API oficial aberta | Bibliotecas não oficiais (`comboios`) exigem autorização da CP. |

A licença de reutilização da MOBILIS e da CP **não está confirmada** (`docs/08-backlog/pendencias.md`).

## Regras decididas no projeto

| Tema | Regra |
|---|---|
| ID público | `{operatorSlug}:{gtfsId}`, separado no **primeiro** `:` (`cm:1503_0`, `mobilis:L3`). `PublicId.parse`. |
| Hora → instante | **meio-dia local da data de serviço − 12 h + segundos** no fuso do feed (`agency_timezone`, por omissão `Europe/Lisbon`). Nunca `date.atTime(h,m)`: falha em horas ≥ 24 e na mudança de hora. Ex.: `25:10:00` com serviço em 2026-03-28 → `2026-03-29T01:10:00Z`. |
| Data de serviço sem `start_date` | Candidatas hoje−1, hoje e hoje+1 (fuso do feed) onde o serviço corre; escolher aquela cujo `[1.ª partida − 30 min, última chegada + 30 min]` contém `observedAt`. Mais de uma → a de **menor distância entre `observedAt` e o ponto médio** da janela. Nenhuma → veículo sem viagem. |
| `shape_dist_traveled` | **Ignorar o valor do produtor** (as unidades variam) e recalcular em metros pela projeção da paragem no shape. |
| Feed sem `shapes.txt` | Gerar o shape `gen:{trip_id}` ligando as paragens por ordem. |
| Horas em branco em paragens intermédias | Interpolar linearmente por `shape_dist` (metros) entre as paragens com hora vizinhas; se só uma de arrival/departure existir, copiar para a outra. |
| `frequencies.txt` | Viagens por frequência são **ignoradas** na v1. |
| `stops.txt` | Só `location_type` vazio ou `0` são paragens de embarque. `1` é uma estação agregadora. |
| Modo | O `route_type` (básico e estendido) é **guardado como dado**, nunca um enum fixo no código. Para mostrar: 3/700–716 autocarro, 2/100–117 comboio, 1/400–405 metro, 0/900–906 elétrico, 4/1000/1200 barco, 7 funicular. |
| Frescura de posição | Aceitar `observedAt` em **[now − 120 s, now + 30 s]**. Sem `timestamp` no veículo → usar o do cabeçalho. Cabeçalho também sem timestamp (0) → **rejeitar o feed inteiro**. Por veículo **e por fonte**, descartar `observedAt` ≤ ao último aceite. |
| Confiança | Base = `trust` da `Source` (0–1, configurado). Os multiplicadores (× 0,5 sem viagem, × 0,7 fora da rota) aplicam-se sobre essa base. |
| Expiração ao vivo | O veículo sai do estado ao vivo **120 s** depois do último `observedAt` (evento `VehicleRemoved`). |
| Fonte parada | Fonte de tempo real (`enabled` e de tipo `GTFS_RT`, `FLEET_GPS`, `DRIVER_APP` ou `PASSENGER`) há **300 s** sem posições aceites (ou sem nenhuma, 300 s depois do arranque) → health `sources` DOWN. Um WARN ao parar e um INFO ao recuperar; nada entre um e outro. |
| Feed GTFS-RT | Só `FULL_DATASET`; `DIFFERENTIAL` é rejeitado. Máx. 16 MB. Ignorar entidades `is_deleted` ou sem posição. |
| Viagem desconhecida no feed ativo | O veículo aparece **sem viagem**, com confiança × 0,5. Nunca lançar exceção. |
| Fora da rota | Desvio > 100 m do shape → manter o progresso anterior e confiança × 0,7. O progresso nunca desce dentro da mesma viagem. |
| Chegadas | Preferência: estimativa explícita da fonte → programado + atraso do veículo ao vivo → programado. Cancelada/`SKIPPED` → excluir. |
| Contrato de entrada | Tudo vira `PositionReport` dentro de `PositionsReported` (um evento **por lote**). O app nunca vê a origem, só a `confidence` e a idade. |

## Armadilhas
- Usar `LocalDate.plusDays(1)` para `24:xx` (erra na mudança de hora: 01:xx não existe em 29/03 em Lisboa).
- Confiar que a MOBILIS do MobilityDatabase está em vigor (está expirada).
- Escrever URLs da Carris Metropolitana de memória (o caminho tem `/v2/`; não existe `gateway.`).
- Esperar TripUpdates da Carris Metropolitana.
- Comparar frescura pela hora de receção em vez do `timestamp` do evento.

## Onde está no código (depois do Plano 1)
`network/internal/gtfs/GtfsReader` (leitura), `network/internal/Timetable` e `ServiceCalendar` (horas e calendário), `ingestion/internal/{VehiclePositionsParser,TripUpdatesParser,PositionValidator}`, `live/internal/{VehicleTracker,ShapeMatcher,ArrivalCalculator}`. Plano: `docs/superpowers/plans/2026-12-15-em-linha-v1-backend.md`.
