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
| Módulo | Responsabilidade |
|---|---|
| **Rede** (`network`) | Operadores, fontes, linhas, paragens, shapes, viagens e horários. Importa GTFS. |
| **Ingestão** (`ingestion`) | Um adaptador por tipo de fonte. Tudo é normalizado num único evento `PositionReported`. |
| **Ao vivo** (`live`) | Estado atual dos veículos em memória, encaixe na rota, atribuição de viagem, previsão e registo de passagens. |
| **API do passageiro** (`passenger`) | REST para consultas e **push** das posições para o app. |
| **Painel do operador** (`operator`) | Futuro: cadastro de rotas e horários pelos privados. |

## Regras
- Os módulos comunicam por **eventos internos** ou por API pública do módulo. Nunca acedem às tabelas uns dos outros.
- O contrato `PositionReported` é a fronteira que, no futuro, pode virar um tópico num broker.
- O app nunca sabe de que fonte veio a posição: só vê **confiança** e **idade**.

Detalhes: [[modelo-de-dados]] · [[stack]]
