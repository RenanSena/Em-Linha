---
tipo: adr
numero: 0005
estado: aceite
data: 2026-12-15
tags: [adr, codigo]
---

# ADR 0005: Reestruturar o código existente em vez de remendar

## Contexto
O código V4 (gerado no Codex) gira em torno de uma "pasta de feeds". O novo modelo gira em torno de "operador + fontes". Ver [[2026-12-14-analise-inicial-codigo-codex]].

## Decisão
Nova estrutura de módulos. Aproveitar a leitura de GTFS e o cálculo de horários (`Timetable`, correto em casos difíceis como o horário de verão e as viagens depois da meia-noite) com os respetivos testes. No app, refazer as telas e o mapa.

## Consequências
- Mais trabalho inicial, mas sem herdar acoplamentos (controller a guardar estado, porta única `Transit`).
