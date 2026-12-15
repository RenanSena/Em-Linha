---
tipo: adr
numero: 0006
estado: aceite
data: 2026-12-15
tags: [adr, api]
---

# ADR 0006: OpenAPI contract-first

## Contexto
A API terá vários consumidores: o app do passageiro, depois o app do motorista e o painel do operador, e possivelmente parceiros (Câmara, RDL). O app atual faz parsing de JSON à mão, campo a campo.

## Decisão
O `openapi.yaml` é a fonte de verdade. O `openapi-generator` gera as interfaces Spring (implementadas pelos controllers) e o cliente Dart usado pelo Flutter.

## Alternativas rejeitadas
- **Code-first (springdoc):** menos passos, mas o contrato vira consequência do código e as mudanças acidentais passam despercebidas.

## Consequências
- O contrato é revisto antes do código e versionado no git.
- Há configuração inicial do gerador.
- O SSE é documentado como `text/event-stream` com o schema do evento. O AsyncAPI fica para quando houver muitos canais.
