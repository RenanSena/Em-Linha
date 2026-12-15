---
tipo: arquitetura
estado: acordado
atualizado: 2026-12-15
tags: [arquitetura, dados]
---

# Modelo de dados

## 1. Rede: o que existe e quando deveria passar
- `Operator` (público | privado) → `Source` (tipo + **nível de confiança**)
- `Line`, `Stop`, `Shape`, `Trip`, `StopTime`, `Calendar`, versionados por importação.
- **Modo de transporte é dado:** tipos estendidos de rota do GTFS.
- **O formato interno é o GTFS** ([[0002-gtfs-como-modelo-interno]]). O painel do operador grava nas mesmas tabelas, e o privado ganha um GTFS exportável.

## 2. Ao vivo: onde está agora
- `VehicleState` (em memória): posição, **ponto encaixado no shape**, viagem atribuída, próxima paragem, atraso, fonte, confiança e instante.
- Enviado ao app por push.

## 3. Histórico: o que aconteceu (diferencial)
- `PositionLog`: particionado por dia, retenção limitada.
- `StopPassage`: "veículo X passou na paragem Y às T". Responde ao "o anterior passou às…" e, acumulado, permite **previsão com histórico real**.

## 4. Passageiro
- Sem conta na v1. Favoritos no telemóvel. GPS não sai do aparelho.

## Decisões de armazenamento
- **PostGIS é necessário:** shapes, encaixe do GPS na rota e paragens próximas. Isto corrige a recomendação da [[2026-12-14-analise-inicial-codigo-codex]], que sugeria removê-lo.
- **Redis não é necessário:** o estado ao vivo fica em memória numa instância única.
