---
tipo: adr
numero: 0007
estado: aceite
data: 2026-12-15
tags: [adr, seguranca]
---

# ADR 0007: Spring Security com JWT preparado, chave de API por fonte e Keycloak adiado

## Contexto
Na v1 nenhum humano faz login: o passageiro é anónimo e a sua API é só leitura. A única escrita é a entrada de posições, feita entre máquinas.

## Decisão
- API do passageiro: pública, só leitura, com limite de pedidos no Caddy.
- Entrada de posições: **chave de API por `Source`**, guardada como hash.
- Spring Security configurado desde já como **OAuth2 Resource Server (JWT)**, para que o futuro emissor de tokens entre só por configuração.

## Alternativas rejeitadas
- **Keycloak já na v1:** mais um servidor Java (512 MB–1 GB de RAM), com base própria e manutenção, para proteger algo que ainda não existe.

## Consequências
- **Gatilho:** o primeiro utilizador humano com login (operador ou motorista). Nesse momento, nova ADR a comparar Keycloak próprio vs. Zitadel ou Auth0 gerido.
