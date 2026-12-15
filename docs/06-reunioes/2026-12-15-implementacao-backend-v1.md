---
tipo: reuniao
data: 2026-12-15
participantes: [fundador, Claude]
tags: [reuniao]
---

# Sessão: implementação do backend v1

## Combinado
Plano 1 concluído, em 16 tarefas, com os módulos `shared`, `api`, `platform`, `network`, `ingestion`, `live` e `passenger` ([[visao-geral]]):
- **Rede:** leitura de GTFS (ficheiro ou URL, `routeFilter`), importação atómica por versão e índice de horários.
- **Ingestão:** polling GTFS-RT a cada 20 s e `POST /api/v1/ingest/positions` com chave de API (`X-Api-Key`, só o SHA-256 fica guardado).
- **Ao vivo:** encaixe na rota, atraso, chegadas `LIVE`/`SCHEDULED`, passagens, histórico particionado e saúde das fontes.
- **Passageiro:** REST e SSE a partir do `openapi.yaml` ([[0006-openapi-contract-first]]).
- **Tarefa 16:** fontes reais no perfil `dev` (MOBILIS, CP, Carris Metropolitana, push de demonstração), script `scripts/push-positions-example.sh` para mostrar à RDL o formato do push, `EndToEndIT` (importação, polling, REST, SSE e health) e README novo.
- Desvios ao spec registados em [[0009-ajustes-ao-spec-na-implementacao-v1]].

## Em discussão
- O GTFS público da MOBILIS usado no perfil `dev` é um modelo vazio. Sem o GTFS real (pedir à Câmara/RDL), a demonstração de Leiria só mostra o veículo do push, sem linha associada.
- A Carris Metropolitana só serve para demonstrar o pipeline real: não publica TripUpdates, as chegadas `LIVE` vêm do atraso do veículo.
- O feed GTFS da Carris Metropolitana tem `stop_times.txt` de cerca de 620 MB descomprimido; o limite por tabela subiu de 512 MB para 1 GiB.
- Risco conhecido: as posições da Carris Metropolitana chegam com 65 a 90 s de idade contra a janela de 120 s, o que pode causar cintilação, oscilação `LIVE`/`SCHEDULED` e um `DOWN` falso; proposta de janela por fonte em [[pendencias]] (precisa de ADR).
- `/api/v1/operators` só lista operadores com uma rede importada (por isso `cp` e `demo` não aparecem), e `ageSeconds` < 60 não é alcançável com a Carris Metropolitana.

## Próximos passos
Ver [[pendencias]]: linhas de demonstração da Carris Metropolitana, `routeFilter` da CP, shapes em laço, healthcheck no Plano 3.
