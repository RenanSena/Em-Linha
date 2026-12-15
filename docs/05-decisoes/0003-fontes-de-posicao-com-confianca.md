---
tipo: adr
numero: 0003
estado: aceite
data: 2026-12-15
tags: [adr, ingestao]
---

# ADR 0003: Fontes de posição normalizadas e com nível de confiança

## Contexto
As posições virão de origens diferentes: GTFS-RT oficial, GPS da frota, app do motorista e, no futuro, o passageiro. Nenhuma tem a mesma qualidade.

## Decisão
Cada `Source` tem um tipo e um nível de confiança. Todo adaptador converte para o evento único `PositionReported` (veículo, ponto, instante, fonte, confiança). O app só vê a confiança e a idade do dado, nunca a origem.

## Consequências
- Ativar uma nova fonte (ex.: check-in do passageiro) é só criar um adaptador.
- O mapa pode exibir de forma diferente conforme a confiança.
- O plano B do [[roadmap]] fica viável sem refatoração.
