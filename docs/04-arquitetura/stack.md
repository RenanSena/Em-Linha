---
tipo: arquitetura
estado: acordado
atualizado: 2026-12-15
tags: [arquitetura, stack]
---

# Stack tecnológica

Acordada na sessão [[2026-12-15-descoberta-produto-e-arquitetura]].

## Backend
| O quê | Onde | Por quê |
|---|---|---|
| Java 21 + **Spring Boot 4.2** | Toda a aplicação | Força do fundador. Threads virtuais para muitas conexões de push. Versão com suporte ([[0008-spring-boot-4]]). |
| **Spring Modulith 2.2** | Fronteiras entre módulos | Um teste falha se um módulo aceder ao interior de outro. Eventos internos persistidos (não se perdem numa queda) e prontos a ser publicados num broker no futuro. |
| PostgreSQL 16 + PostGIS | Rede, histórico, geografia | Encaixe do GPS no shape, paragens próximas e particionamento nativo por dia. |
| JdbcClient + `COPY` | Acesso a dados | Carga GTFS em lote e consultas espaciais. JPA fica fora do núcleo. |
| Flyway | Migrações | Padrão de mercado; já existente. |
| **OpenAPI contract-first** | Contrato da API | O `openapi.yaml` é a fonte; gera as interfaces Spring e o cliente Dart. Ver [[0006-openapi-contract-first]]. |
| **SSE** | Push das posições para o app | Fluxo só servidor → app. HTTP comum, reconexão automática. |
| Estado ao vivo em memória | Módulo Ao vivo | Instância única; sem Redis. |
| Spring Security (Resource Server JWT) + chave de API por fonte | Segurança | Ver [[0007-seguranca-jwt-preparado-keycloak-adiado]]. |
| Actuator + Micrometer | Saúde e métricas | Detetar uma fonte parada antes do passageiro. |
| JUnit 5, Testcontainers, testes do Modulith | Testes | Verificação real da base e da arquitetura. |

## App
| O quê | Onde | Por quê |
|---|---|---|
| Flutter | iOS + Android; app do motorista como outra variante no futuro | Um código, duas lojas. |
| **MapLibre** + **OpenFreeMap** | Mapa ao vivo | Mapa vetorial com estilo próprio e sem custo por carregamento. |
| Riverpod | Estado | Push ao vivo, três telas ligadas e favoritos, de forma testável. |
| Cliente Dart gerado do OpenAPI | Chamadas à API | Acaba com o parsing de JSON à mão. |
| Notificações locais | Avisos | Já existente. O FCM entra com o alerta "taxiiii". |

## Infraestrutura
| O quê | O que é | Por quê |
|---|---|---|
| VPS na UE (ex.: Hetzner) | Servidor Linux alugado, sempre ligado, ~€5–15/mês | Simples, barato e alinhado com o RGPD. |
| Docker Compose | O mesmo do ambiente local | Paridade entre desenvolvimento e produção. |
| Caddy | Reverse proxy à frente da aplicação | HTTPS automático e limite de pedidos. |
| `pg_dump` diário para armazenamento externo | Backup | Sobreviver à perda do servidor. |
| GitHub Actions | CI | Nada quebrado chega ao servidor. |

## Fora de propósito (com gatilho para entrar)
| Item | Entra quando |
|---|---|
| Redis | Mais de uma instância precisar partilhar o estado ao vivo |
| Kafka / RabbitMQ | Ingestão precisar escalar à parte (ver [[0001-monolito-modular]]) |
| Kubernetes, AWS/GCP | Várias instâncias e equipa de operação |
| Keycloak | Primeiro utilizador humano com login (operador ou motorista) |
| AsyncAPI | Muitos canais assíncronos além do SSE de posições |
