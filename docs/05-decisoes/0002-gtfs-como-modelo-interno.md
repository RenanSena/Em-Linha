---
tipo: adr
numero: 0002
estado: aceite
data: 2026-12-15
tags: [adr, dados]
---

# ADR 0002: GTFS como modelo interno da rede

## Contexto
Operadores públicos fornecem GTFS. Operadores privados não têm GTFS e vão cadastrar rotas no nosso painel.

## Decisão
As tabelas da rede seguem o modelo GTFS (linhas, paragens, shapes, viagens, horários, calendários). O painel do operador grava nas mesmas tabelas. O modo de transporte usa os tipos estendidos de rota do GTFS.

## Consequências
- Um único caminho de leitura para público e privado.
- O operador privado ganha **exportação GTFS** (pode entrar no Google Maps), o que reforça a venda.
- Novos modais não exigem mudanças no código.
