---
tipo: arquitetura
estado: acordado
atualizado: 2026-12-15
tags: [arquitetura]
---

# Visão geral da arquitetura

Estilo: **monólito modular** ([[0001-monolito-modular]]).

## Contexto (C4, nível 1)
```
 Passageiro ──(app Flutter)──┐
                             ▼
 Operador privado ──(painel, futuro)──► [ Em Linha (Spring Boot) ] ──► PostgreSQL + PostGIS
                             ▲
 Fontes de posição ──────────┘
   GTFS-RT · GPS da frota · app do motorista · passageiro (futuro)
```

## Módulos (C4, nível 2/3)
Módulos reais do código (`pt.emlinha.*`), verificados pelo `ModularityTest` (Spring Modulith).

| Módulo | Responsabilidade |
|---|---|
| **Partilhado** (`shared`) | Tipos de valor sem dependências: `PublicId`, `GeoPoint`, `Confidence`, `Polyline`/`PolylineCodec`, `InvalidRequestException`. |
| **API gerada** (`api`) | Interfaces e modelos gerados a partir de `api/openapi.yaml` ([[0006-openapi-contract-first]]). Sem lógica. |
| **Plataforma** (`platform`) | Transversal: segurança (`SecurityConfig`), erros RFC 9457 (`ProblemDetailsAdvice`) e o `Clock` da aplicação. |
| **Rede** (`network`) | Operadores, fontes, linhas, paragens, shapes, viagens e horários. Importa GTFS (ficheiro ou URL, com `routeFilter`) e ativa versões de forma atómica. |
| **Ingestão** (`ingestion`) | Polling de GTFS-RT (posições e TripUpdates) e push autenticado por chave de API. Valida e publica `PositionsReported` e `ArrivalEstimatesReported`. |
| **Ao vivo** (`live`) | Estado dos veículos em memória, encaixe na rota, atraso, chegadas (`LIVE` ou `SCHEDULED`), passagens, histórico de posições e saúde das fontes (`sources`). |
| **Passageiro** (`passenger`) | REST (`/api/v1/...`) e SSE (`.../vehicles/stream`) para consulta e push das posições ao app. |
| **Painel do operador** (`operator`) | Futuro: cadastro de rotas e horários pelos privados. |

A ligação das fontes reais está no perfil `dev` do `application.yml`.

## Regras
- Os módulos comunicam por **eventos internos** ou por API pública do módulo. Nunca acedem às tabelas uns dos outros.
- O contrato `PositionReported` é a fronteira que, no futuro, pode virar um tópico num broker.
- O app nunca sabe de que fonte veio a posição: só vê **confiança** e **idade**.

Detalhes: [[modelo-de-dados]] · [[stack]]
