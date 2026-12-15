---
tipo: adr
numero: 0008
estado: aceite
data: 2026-12-15
tags: [adr, stack]
---

# ADR 0008: Spring Boot 4.2 em vez de 3.5

## Contexto
O código V4 usava Spring Boot 3.5.8, e o plano inicial manteve essa versão sem verificar o suporte. O **suporte gratuito do 3.5 terminou em 30/06/2026** (última versão: 3.5.16). O 4.0 perde o suporte gratuito em 31/12/2026. Ainda não havia código novo escrito, por isso mudar agora não tem custo de migração.

## Decisão
Versões confirmadas no Maven Central em 2026-12-15:
- Spring Boot **4.2.0** (Spring Framework 7.1, Spring Security 7.2, Jackson 3.1, Testcontainers 2.0.5, Flyway 12)
- Spring Modulith **2.2.0** (compilado contra o Boot 4.2.0)
- openapi-generator **7.28.0** com `useSpringBoot4=true` e `useJackson3=true`
- Java 21

## Alternativas rejeitadas
- **3.5:** sem correções de segurança gratuitas desde junho de 2026.
- **4.0:** o suporte gratuito acaba em duas semanas.
- **4.1:** válido (suporte até jul/2027, segundo fontes de terceiros), mas o 4.2 é a linha mais recente e dá mais tempo.

## Consequências
- Jackson em `tools.jackson.*`; starters modulares (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`); `PostgreSQLContainer` não genérico do Testcontainers 2.
- APIs destas versões devem ser consultadas no **context7** antes de escritas.
- Rever a versão a cada linha nova do Boot (ciclo de cerca de 6 meses).
- Lição registada: **verificar o suporte das versões herdadas antes de planear**.

Fontes: https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/ · https://spring.io/blog/2025/02/13/support-policy-updates
