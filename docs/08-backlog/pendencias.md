---
tipo: backlog
atualizado: 2026-12-15
tags: [backlog]
---

# Pendências e perguntas em aberto

## Negócio
- [ ] Marcar a abordagem à **Câmara de Leiria** e à **RDL**.
- [ ] Perguntar à RDL: *que sistema de GPS os autocarros têm e como exporta os dados?*
- [ ] Verificar o acesso a tempo real da **CP** (navegante ou pedido direto).
- [ ] Confirmar a licença de reutilização do GTFS da MOBILIS e da CP.
- [ ] Modelo de receita para o passageiro (grátis? anúncios? premium?).

## Pesquisa
- [ ] Ler avaliações do **PAROU** e do **Mobis Leiria** na Google Play e na App Store.
- [ ] Ver se a plataforma **navegante** tem API para programadores.

## Futuro (com gatilho)
- [ ] **n8n** para **alertas** (fonte parada → Telegram/email, a partir do health `sources` do backend) e **onboarding de operadores privados** (contacto → organização do onboarding). Fica **fora do núcleo** (ingestão e chegadas continuam em Java). Entra no Plano 3 (infraestrutura) quando houver a primeira automação de operação ou negócio que se repete todas as semanas. Custo: +1 serviço no VPS (~300–500 MB de RAM), mais superfície exposta e mais manutenção. Decidido em 2026-12-15.

## Técnico
- [x] Fechar a [[stack]].
- [x] Escrever o documento de design completo ([[2026-12-15-em-linha-v1-design]]).
- [ ] **Pedir à Câmara/RDL o GTFS atual da MOBILIS** (primeiro contacto). Mais urgente: o GTFS público ligado no perfil `dev` (Mobility Database, `tld-7877-202510190038`) é um modelo vazio (só cabeçalhos e uma linha de vírgulas por tabela), por isso o operador `mobilis` fica sem linhas.
- [x] Backend v1 (Plano 1): rede, ingestão, ao vivo, API REST e SSE, fontes reais no perfil `dev`, script de push e teste ponta a ponta ([[2026-12-15-implementacao-backend-v1]], [[0009-ajustes-ao-spec-na-implementacao-v1]]).
- [ ] Escolher as linhas de demonstração da Carris Metropolitana: hoje o `routeFilter` do `cm-gtfs` e do `cm-rt` usa 4 rotas da A2L1N (`[A2L1N]4708_0`, `4715_0`, `4602_0`, `4701_0`), escolhidas por empate (1 veículo cada na amostra gravada de 10 veículos).
- [ ] `routeFilter` da CP (Linha do Oeste): descarregar o GTFS do Transitland (`f-eyc-cp`) para `feeds/cp/gtfs.zip`, inspecionar o `routes.txt` e preencher os `route_id`.
- [ ] Progresso preso em shapes em laço (usar projeção em janela ou reset): o encaixe na rota pode ficar preso quando a shape passa duas vezes pelo mesmo ponto.
- [ ] O healthcheck do contentor já usa `/actuator/health/liveness` (`compose.yaml`). Plano 3: repetir a regra no orquestrador de produção (liveness para reiniciar, nunca o agregado `/actuator/health`).
- [ ] Registar domínio, criar VPS e destino de backup (tarefas no plano).
- [ ] **Janela de 120 s vs. latência da Carris Metropolitana.** As posições da CM chegam com 65 a 90 s de idade na origem, contra a janela de 120 s (`MAX_AGE` do validador, `STALE_AFTER` do registo, frescura das chegadas). Efeitos: cintilação no mapa, oscilação `LIVE`/`SCHEDULED` e possível `DOWN` falso do health `sources`. Correção proposta: `config.maxPositionAgeSeconds` por fonte (por omissão 120), aplicado nos três sítios. Precisa de ADR nova, porque altera a regra do spec (ver riscos conhecidos na [[0009-ajustes-ao-spec-na-implementacao-v1]]).
- [ ] **Importar um feed grande sem `routeFilter` materializa todos os `stop_times` em memória** e pode rebentar um VPS pequeno (OOM). O import da CP tem de ficar filtrado (`routeFilter` da Linha do Oeste) até haver importação em *streaming*.
- [ ] **`/actuator/prometheus` é público** (a app deixa-o passar na segurança para o scraping). Plano 3: no Caddy, bloquear `/actuator/**` exceto os endpoints de health, e raspar o Prometheus pela rede interna.
- [ ] **Criar um perfil de produção/demo sem `dev-calendar-shift`.** Hoje o compose usa `dev` por omissão (`SPRING_PROFILES_ACTIVE`), que desloca o calendário MOBILIS de 2025 para a semana atual e liga as fontes de demonstração. Plano 3: perfil próprio, e o compose de produção não pode herdar `dev`.
