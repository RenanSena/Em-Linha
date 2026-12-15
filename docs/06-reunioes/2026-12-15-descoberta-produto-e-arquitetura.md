---
tipo: reuniao
data: 2026-12-15
participantes: [fundador, Claude]
tags: [reuniao]
---

# Sessão: descoberta do produto e arquitetura

## Combinado
- Produto com dois lados: passageiro e operador privado pagante ([[visao]]).
- Começar com autocarro e comboio, mas evolutivo por modal.
- Passageiro como fonte: só no futuro e como complemento ([[passageiro-como-fonte]]).
- Mercado inicial: **Leiria**. Primeiro abordar a Câmara e a RDL. Se não der, plano B ([[0004-leiria-como-mercado-inicial]], [[roadmap]]).
- Dores principais: "já passou?" e horários pouco confiáveis.
- Telas: mistura cartão → mapa → fita da linha ([[fluxo-de-telas]]).
- Arquitetura: **monólito modular** ([[0001-monolito-modular]]).
- Modelo de dados proposto ([[modelo-de-dados]]).

- Stack tecnológica fechada ([[stack]]).
- OpenAPI **contract-first** ([[0006-openapi-contract-first]]).
- Segurança: JWT preparado, chave de API por fonte e **Keycloak adiado** até ao primeiro login humano ([[0007-seguranca-jwt-preparado-keycloak-adiado]]).
- Vault criado em `docs/`, dentro do repositório, versionado com o código.

## Em discussão
- (nada)

## Aprovado no fim da sessão
- Documento de design da v1 ([[2026-12-15-em-linha-v1-design]]).

## Próximos passos
Ver [[pendencias]].
