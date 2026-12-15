---
tipo: adr
numero: 0001
estado: aceite
data: 2026-12-15
tags: [adr, arquitetura]
---

# ADR 0001: Monólito modular em Spring Boot

## Contexto
Uma pessoa a desenvolver, sênior em Java/Spring, sem experiência em cloud. Mercado inicial: Leiria, com algumas dezenas de autocarros (~10 msg/s). Mesmo Portugal inteiro (~10 mil veículos a cada 10 s) dá cerca de 1.000 msg/s, o que uma aplicação com PostgreSQL aguenta.

## Decisão
Uma aplicação Spring Boot dividida em módulos com fronteiras rígidas (Rede, Ingestão, Ao vivo, API do passageiro, Painel do operador), comunicando por eventos internos e um contrato único `PositionReported`.

## Alternativas rejeitadas
- **Microsserviços + Kafka:** capacidade que não será usada. Custo alto de operação e depuração. Fronteiras congeladas antes de conhecer bem o domínio.
- **Backend-as-a-service (Supabase/Firebase):** resolve a parte fácil (auth, push). A parte difícil (GTFS, previsão, encaixe na rota) continuaria em Java, dividida entre duas plataformas, com dependência de fornecedor e custo que cresce com o volume de posições.

## Consequências
- Um deploy só, operação barata e depuração simples.
- Escala até uma instância grande.
- **Gatilhos para extrair serviços:** a ingestão precisar escalar separadamente, uma equipe com várias pessoas em conflito no código, ou disponibilidade diferente por módulo. Nesse caso, `PositionReported` passa a ser um tópico num broker.
