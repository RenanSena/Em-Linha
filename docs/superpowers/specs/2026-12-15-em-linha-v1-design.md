---
tipo: design
estado: aprovado
data: 2026-12-15
tags: [design, spec]
---

# Em Linha v1: documento de design

> Documento para quem vai planear e construir a v1. Resume tudo o que foi decidido em [[2026-12-15-descoberta-produto-e-arquitetura]]. As ADRs em `05-decisoes/` têm o raciocínio completo.

## 1. Intenção e porquê

O passageiro quer saber **onde está o seu transporte agora** e **se pode confiar na hora indicada**. As duas dores ditas pelo fundador:
1. Não saber se o autocarro **já passou**.
2. **Horários pouco confiáveis.**

O negócio tem dois lados: o passageiro (app grátis) e o **operador privado** (cliente pagante que compra rastreamento e passa a aparecer no app). O diferencial contra PAROU, Movize, Moovit e Mobis Leiria: **fontes de posição próprias** (os concorrentes só consomem dados públicos), **transparência do dado**, **"já passou?" como resposta de primeira classe** e **design superior**.

A v1 existe para uma coisa concreta: **uma demonstração convincente à Câmara de Leiria e à RDL** (operadora da rede MOBILIS), para obter acesso ao GPS da frota. Ver [[0004-leiria-como-mercado-inicial]].

## 2. Objetivos, não-objetivos e anti-objetivos

### Objetivos da v1
- G1. Leiria com **horários reais**: GTFS da MOBILIS + CP (Linha do Oeste), no fluxo de telas completo.
- G2. **Tempo real com dados reais** em Lisboa, via GTFS-RT da Carris Metropolitana, com movimento suave no mapa.
- G3. **Ingestão aberta a qualquer fonte**: um contrato único `PositionReported`. Ligar o GPS da RDL deve ser só escrever um adaptador.
- G4. Responder **"o anterior passou às…"** sempre que houver dado ao vivo.
- G5. Base sólida: módulos verificados, contrato OpenAPI, testes e deploy num VPS.

### Não-objetivos (ficam para depois, sem exigir refazer nada)
Painel do operador, app do motorista, check-in do passageiro, alerta sonoro "taxiiii", contas de utilizador, Keycloak, transbordos, planeamento multi-perna, bilhética, previsão com base no histórico (os dados começam a ser recolhidos na v1, mas o modelo vem depois).

### Anti-objetivos (falhas mesmo que "funcione")
- **Fingir precisão:** mostrar horário programado como se fosse ao vivo, ou uma posição velha sem indicar a idade.
- O GPS do passageiro **sair do telemóvel**.
- Mapa com custo por carregamento (Google Maps/Mapbox).
- Infraestrutura que o fundador não consegue operar sozinho.
- Módulos que acedem às tabelas uns dos outros (o "modular" degrada-se em convenção).

## 3. Restrições
- Uma pessoa a desenvolver, sênior em Java/Spring, sem experiência em cloud.
- Operação num único VPS na UE (~€5–15/mês), com Docker Compose.
- RGPD.
- Código, identificadores e comentários **em inglês**. Documentação em português.
- Clean Code e SOLID como base. Sem over-engineering.
- Dados: MOBILIS só tem GTFS estático; a CP não tem tempo real aberto; a Carris Metropolitana tem GTFS-RT aberto ([[dados-abertos-portugal]], [[leiria]]).

## 4. Abordagens consideradas

| Abordagem | Resumo | Decisão |
|---|---|---|
| **A. Monólito modular Spring Boot** | Uma aplicação, módulos com fronteiras verificadas, eventos internos | **Escolhida** |
| B. Microsserviços + Kafka | Serviços separados ligados por tópicos | Rejeitada: o volume não justifica (~10 msg/s em Leiria, ~1.000 msg/s em Portugal inteiro); custo operacional alto para uma pessoa; fronteiras congeladas cedo demais |
| C. Backend-as-a-service | Supabase/Firebase + Java só para GTFS | Rejeitada: resolve a parte fácil, a difícil fica dividida entre duas plataformas; dependência de fornecedor; custo cresce com o volume |

Detalhes: [[0001-monolito-modular]]. O código V4 existente é **reestruturado, não remendado** ([[0005-reestruturar-codigo-existente]]): aproveitam-se a leitura de GTFS e o cálculo de horários (`Timetable`) com os respetivos testes.

## 5. Arquitetura

### 5.1 Módulos (Spring Modulith)

Pacote raiz `pt.emlinha`. Cada módulo expõe apenas uma API pública (pacote raiz do módulo) e eventos; o resto é interno. O `ApplicationModules.verify()` corre nos testes.

| Módulo | Responsabilidade | Publica | Consome |
|---|---|---|---|
| `network` | Operadores, fontes, versões de feed, linhas, paragens, shapes, viagens, horários e calendários. Importação GTFS. Índice de horários em memória. | `NetworkVersionActivated` | — |
| `ingestion` | Adaptadores por tipo de fonte, agendamento de pull, endpoint de push autenticado por chave de API. Normaliza tudo em `PositionReported`. | `PositionReported`, `ArrivalEstimatesReported` | `network` (API: fontes ativas) |
| `live` | Estado atual por veículo, encaixe no shape, atribuição de viagem, deteção de passagem em paragem, cálculo de chegada, histórico. | `VehicleStateChanged`, `StopPassageDetected` | `PositionReported`, `ArrivalEstimatesReported`, `network` (API) |
| `passenger` | Implementa a API do passageiro (interfaces geradas do OpenAPI) e o SSE. | — | `network`, `live` (APIs), `VehicleStateChanged` |
| `shared` | Tipos de valor comuns (ex.: `GeoPoint`, `OperatorId`, `Confidence`). Sem lógica de negócio. | — | — |

`operator` (painel) fica fora da v1, mas o nome e a fronteira estão reservados.

### 5.2 Contrato central: `PositionReported`
```
PositionReported {
  SourceId source
  String vehicleRef          // id do veículo na fonte
  GeoPoint position
  Instant observedAt
  Confidence confidence      // herdada da Source, ajustável pelo adaptador
  @Nullable String routeRef  // id da linha na fonte, se existir
  @Nullable String tripRef   // id da viagem na fonte, se existir
  @Nullable LocalDate serviceDate
  @Nullable Integer stopSequence
  @Nullable String stopRef
  @Nullable Double bearing, speed
}
```
- Os eventos são publicados pelo mecanismo do Spring Modulith (registo de publicação persistido), consumidos por `live`.
- Para não persistir milhares de eventos por minuto no registo, os adaptadores publicam **um evento por snapshot/lote** (`PositionsReported(List<...>)`). **Decisão do builder:** escolher entre o evento por lote e o evento individual, desde que o registo de publicação não se torne um gargalo. Volume de referência: Carris Metropolitana com centenas de veículos a cada ~20 s.

### 5.3 Fluxo ao vivo
```
Adaptador (pull GTFS-RT a cada 20 s | push HTTP)
  → valida (frescura ≤ 120 s, coordenadas, não regredir no tempo por veículo)
  → PositionsReported
live:
  → resolve veículo e viagem (tripRef direto; ou routeRef + horário; sem isso: sem viagem)
  → encaixa no shape da viagem (PostGIS ST_LineLocatePoint ou equivalente em memória)
  → calcula a distância percorrida no shape e o atraso face ao horário interpolado
  → deteta passagens: a distância ultrapassou a de uma paragem → StopPassage
  → atualiza VehicleState em memória → VehicleStateChanged
  → grava PositionLog (lote)
passenger:
  → SSE envia o estado aos subscritores da linha, no máximo 1 atualização a cada 5 s por veículo
app:
  → anima o marcador AO LONGO DO SHAPE entre duas leituras
```

### 5.4 Cálculo de chegada (v1)
Ordem de preferência para a chegada de uma viagem a uma paragem:
1. Estimativa explícita da fonte (ex.: TripUpdates ou endpoint de previsões da Carris Metropolitana). Marcada `live`.
2. Horário programado + **atraso atual do veículo** (do encaixe no shape). Marcada `live`.
3. Horário programado. Marcada `scheduled`.

Sem previsão com histórico na v1, mas `StopPassage` e `PositionLog` já são gravados para alimentá-la depois.

### 5.5 Atribuição de viagem sem `tripRef`
Fontes de GPS de frota costumam enviar só o veículo e a posição. **Na v1:** se a fonte não indicar viagem nem linha, o veículo aparece no mapa **sem viagem** (sem chegada calculada), com a confiança reduzida. A inferência automática da viagem (cruzar shape + horário) é um trabalho próprio para a fase 2, quando o formato do GPS da RDL for conhecido.

## 6. Modelo de dados

PostgreSQL 16 + PostGIS. Migrações Flyway. Todas as tabelas da rede têm `feed_version_id`.

| Tabela | Campos principais | Notas |
|---|---|---|
| `operator` | id, slug, name, kind (`PUBLIC`/`PRIVATE`) | |
| `source` | id, operator_id, type (`GTFS_STATIC`, `GTFS_RT`, `FLEET_GPS`, `DRIVER_APP`, `PASSENGER`), trust (0–1), config jsonb, api_key_hash, enabled | Uma fonte estática por operador na v1 |
| `feed_version` | id, operator_id, source_id, digest, imported_at, active | **Importa numa versão nova e ativa no fim, de forma atómica**; mantém a anterior até ao fim |
| `route` | feed_version_id, gtfs_id, short_name, long_name, route_type, color, text_color | `route_type` com tipos estendidos GTFS |
| `stop` | feed_version_id, gtfs_id, name, location geography(Point), parent_station | |
| `shape` | feed_version_id, gtfs_id, path geography(LineString) | Se o GTFS não tiver shapes: gerar a partir da sequência de paragens (linha reta entre paragens) |
| `trip` | feed_version_id, gtfs_id, route, service_id, shape, headsign, direction_id | |
| `stop_time` | feed_version_id, trip, stop_sequence, stop, arrival_s, departure_s, shape_dist, pickup, drop_off | `shape_dist` calculado na importação se ausente |
| `calendar`, `calendar_date` | conforme GTFS | |
| `vehicle` | id, operator_id, label | |
| `vehicle_source_ref` | vehicle_id, source_id, external_ref | O mesmo veículo pode vir de várias fontes |
| `position_log` | vehicle_id, observed_at, location, source_id, trip ref, shape_dist, confidence | **Particionada por dia**. Retenção de 30 dias (decisão do builder: job de limpeza que remove partições) |
| `stop_passage` | vehicle_id, trip ref, service_date, stop ref, passed_at, delay_s, source_id | Guardado indefinidamente na v1 (pequeno e valioso) |

**Âmbito da Carris Metropolitana na v1:** só as **linhas de demonstração** listadas em `source.config` (3 a 5 linhas). A importação filtra o GTFS estático por essas linhas, e a ingestão descarta veículos de outras linhas. Isto elimina o risco de memória e o tempo de importação para a demo. *(Decisão do Claude.)*

**GTFS da MOBILIS:** o fundador não tem o ficheiro. Existe um feed **oficial** "RDL Rodoviária do Lis" no MobilityDatabase (`tld-7877`, 9 linhas, provavelmente a MOBILIS), mas o calendário de serviço **termina em dezembro de 2025** e a rede foi reestruturada em 2026. Por isso:
- **Desenvolvimento e testes:** usar esse feed (download: https://files.mobilitydatabase.org/tld-7877/tld-7877-202510190038/tld-7877-202510190038.zip). Em ambiente de desenvolvimento, uma opção de configuração desloca as datas do calendário para o presente, para ver chegadas. Nunca em produção.
- **Demo:** pedir o GTFS atual à Câmara/RDL. Esse pedido é o **primeiro contacto** com eles. Sem o ficheiro atual, Leiria não aparece na demo com horários reais, e a demo assenta em Lisboa ao vivo.
- O feed `tld-7876` (RDL II, comunitário, 141 linhas) é a rede regional da CIM Região de Leiria: fica fora da v1.
- A licença destes feeds não está indicada: confirmar ([[pendencias]]).

**Entrada dos GTFS estáticos:** `source.config` aceita uma URL (download agendado, diário, com digest para evitar reimportar) ou um ficheiro carregado manualmente num diretório montado. *(Decisão do Claude.)*

**IDs públicos na API:** `{operatorSlug}:{gtfsId}` (ex.: `mobilis:L3`). Estáveis entre versões de feed enquanto o operador não mudar os ids GTFS.

**Índice de horários em memória:** reconstruído a partir da base a cada `NetworkVersionActivated` e no arranque. Reaproveita a lógica do `Timetable` atual (cálculo "meio-dia − 12h", serviços depois da meia-noite, exceções de calendário). Leiria e a Carris Metropolitana cabem em memória; definir `-XX:MaxRAMPercentage` no container e medir com os ZIP reais.

**RGPD:** posições de veículos de frota não são dados pessoais por si só. Com o app do motorista (fase 2), passam a sê-lo durante o turno: a retenção e a base legal serão revistas nessa altura.

## 7. API (OpenAPI contract-first)

Ficheiro `api/openapi.yaml`, prefixo `/api/v1`. Gera as interfaces Spring (`interfaceOnly`) e o cliente Dart. Ver [[0006-openapi-contract-first]].

| Método e caminho | Devolve | Serve |
|---|---|---|
| `GET /operators` | Operadores e modos disponíveis | Onboarding, filtros |
| `GET /networks/{operator}/stops` | Todas as paragens (id, nome, coordenadas, linhas) | **O app calcula as mais próximas localmente** (o GPS não sai do telemóvel) |
| `GET /networks/{operator}/lines` | Linhas | Pesquisa |
| `GET /lines/{lineId}` | Linha com sentidos, paragens ordenadas e shapes (polyline codificada) | Fita da linha, mapa |
| `GET /stops/{stopId}/arrivals` | Próximas chegadas: linha, destino, hora, `live`/`scheduled`, atraso, idade do dado, **última passagem** | Cartão da paragem (tela 1) |
| `GET /lines/{lineId}/vehicles` | Estado atual dos veículos da linha | Carga inicial da fita e do mapa focado numa linha |
| `GET /lines/{lineId}/vehicles/stream` | SSE `text/event-stream`: eventos `vehicle` e `vehicle-removed` | Movimento ao vivo de uma linha |
| `GET /vehicles?bbox=minLon,minLat,maxLon,maxLat` | Todos os veículos na área, **incluindo os sem linha/viagem** | Aba "Mapa" sem linha selecionada |
| `GET /vehicles/stream?bbox=...` | SSE da área (o app reabre o stream quando o enquadramento muda de forma significativa) | Idem |
| `GET /journeys?from&to` | Viagens diretas (comportamento atual mantido) | Planeamento simples |
| `POST /ingest/positions` | 202 | Fontes por push. Header `X-Api-Key`. Formato genérico JSON, documentado no contrato |

Estado do veículo no contrato: `id, operatorId, lineId?, tripId?, position, bearing?, observedAt, ageSeconds, confidence, nextStop?, delaySeconds?, progress (distância no shape)?`.

Erros: `application/problem+json` (RFC 9457) via `@ControllerAdvice`.

## 8. Segurança
Ver [[0007-seguranca-jwt-preparado-keycloak-adiado]].
- Endpoints do passageiro: públicos, só leitura, com rate limit no Caddy.
- `POST /ingest/positions`: chave de API por `source` (hash na base, comparação em tempo constante).
- Spring Security configurado como OAuth2 Resource Server, com a cadeia JWT preparada mas sem emissor ativo na v1.
- Sem URLs de fontes vindas do cliente. As fontes são configuradas só por migração/administração.

## 9. App Flutter

Ver [[fluxo-de-telas]] e [[stack]].
- **Estrutura por funcionalidade:** `features/stop_card`, `features/live_map`, `features/line_strip`, `features/favorites`, `core/api` (cliente gerado), `core/design` (tokens de cor, tipografia e componentes).
- **Estado:** Riverpod. Um provider de stream SSE por linha, partilhado entre o mapa e a fita.
- **Mapa:** MapLibre com estilo próprio sobre tiles OpenFreeMap (atribuição ODbL obrigatória no ecrã). Interpolação do marcador **ao longo do shape** entre leituras; nunca em linha reta através de quarteirões.
- **Regras visuais:** selo de idade do dado; verde = ao vivo, amarelo = horário; "anterior passou às…".
- **Primeiro uso:** sem favoritos, paragens mais próximas pelo GPS (opcional; recusa tratada com pesquisa manual).
- **Favoritos:** no dispositivo.
- **Região:** seletor de região no topo (Leiria | Lisboa), lembrado no dispositivo. No primeiro uso, sugerido pelo GPS (quando permitido), senão Leiria. Na demo, troca-se para Lisboa para mostrar o tempo real. *(Decisão do Claude.)*
- **Autocarro e comboio "no mesmo cartão"** significa uma **lista mista de favoritos** (cartões separados por paragem). Juntar uma paragem MOBILIS e a estação CP próxima num só cartão exige agrupar paragens entre feeds: fica fora da v1. *(Decisão do Claude.)*
- **Planeador de viagens e lembrete de partida atuais:** saem do app na v1. O `GET /journeys` mantém-se só no backend; o lembrete volta junto com o alerta "taxiiii". *(Decisão do Claude.)*
- Os widgets atuais (`main.dart`, `city.dart`, `planner.dart`) são substituídos. O mapa estático de Lisboa (`lisboa.webp`) sai.

## 10. Infraestrutura e operação
- VPS na UE + Docker Compose: `app`, `db` (postgis), `caddy`. Sem Redis.
- Caddy: HTTPS automático, rate limit e compressão.
- Backups: `pg_dump` diário para armazenamento externo, com o restauro testado uma vez antes da demo.
- Actuator: health, métricas por fonte (última posição recebida, rejeições, latência). Alerta simples quando uma fonte para por mais de 5 min (decisão do builder: canal do alerta).
- GitHub Actions: build, testes e verificação do contrato em cada push.
- O compose local continua a ser o ambiente de desenvolvimento.
- **Nada está publicado** (resposta do fundador): as migrações V1/V2 antigas são apagadas e a base começa numa V1 nova. Os endpoints antigos (`/api/lines`, `/api/vehicles`, `/api/stops?source=`) deixam de existir sem compatibilidade.
- **Não há VPS, domínio nem destino de backup.** O plano inclui tarefas explicadas do zero: escolher e criar o VPS, registar o domínio e apontar o DNS, endurecer o servidor (SSH por chave, firewall, atualizações automáticas), instalar o Docker, ligar o Caddy e configurar o backup externo (ex.: armazenamento de objetos do mesmo fornecedor). Isto fica **no fim da fase 1**, porque tudo corre localmente até lá.

## 11. Testes
- **Arquitetura:** `ApplicationModules.verify()`.
- **Domínio puro** (JUnit): encaixe no shape, deteção de passagem, cálculo de chegada e calendário (casos herdados do `Timetable`: meia-noite, exceções, cancelamentos, horário de verão).
- **Integração** (Testcontainers + PostGIS): importação GTFS com ativação atómica, ingestão GTFS-RT de um ficheiro real gravado, endpoint de push com chave válida e inválida, SSE.
- **Contrato:** os controllers implementam as interfaces geradas (falha de compilação se divergirem).
- **Flutter:** testes de widget das três telas (ao vivo, só horário, sem dados, erro de ligação), teste do provider SSE com stream falso.

## 12. Entregáveis da fase 1 (critério de "pronto para a demo")

**Sem data marcada** (resposta do fundador). A lista de cortes abaixo só se aplica se surgir uma data.

**Ordem de construção:** fatia vertical primeiro. Uma linha da Carris Metropolitana ponta a ponta (ingestão → ao vivo → SSE → app com mapa) sobre a estrutura modular, depois alargar. Se o tempo apertar, corta-se por esta ordem: alerta de fonte parada → particionamento automático (usar uma tabela simples e particionar depois) → CP → fita da linha. **Nunca se corta:** fronteiras do Modulith, contrato OpenAPI e selo de idade do dado. *(Decisão do Claude.)*

1. MOBILIS e CP Linha do Oeste importados; o cartão da paragem mostra as próximas chegadas marcadas como horário.
2. Carris Metropolitana ao vivo: autocarros a mexer-se suavemente no mapa, fita da linha com "passou às…" e chegadas `live`.
3. Um script/adaptador de exemplo que envia posições por `POST /ingest/positions`, para mostrar à RDL como seria a integração.
4. App instalável em Android (APK assinado de teste) apontando para o VPS com HTTPS.
5. Vault e ADRs atualizados.

## 13. Decisões deixadas ao builder
- Evento por lote vs. individual (5.2), desde que o volume da Carris Metropolitana seja suportado.
- Encaixe no shape em PostGIS ou em memória (JTS), conforme a medição.
- Biblioteca de partições (`pg_partman` vs. job próprio).
- Canal de alerta de fonte parada.
- Detalhes do estilo do mapa e dos tokens de design, dentro das regras visuais acordadas.

## 14. Riscos
- **Parceria com a Câmara/RDL não acontecer:** mitigado pelo plano B do [[roadmap]].
- **Formato do GPS da RDL desconhecido:** a atribuição de viagem pode exigir inferência (5.5).
- **Licença dos GTFS:** confirmar antes de publicar nas lojas ([[pendencias]]).
- **Memória do índice de horários** com feeds grandes: medir com os ZIP reais.
- **Limites de uso da API da Carris Metropolitana:** verificar os termos e respeitar o intervalo de pull.
