---
tipo: plano
estado: aguarda-revisao
data: 2026-12-15
tags: [plano, backend]
---

# Em Linha v1: plano de implementação do backend (Plano 1 de 3)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Reconstruir o backend como monólito modular (Spring Modulith) que importa GTFS por operador, ingere posições de qualquer fonte, calcula estado ao vivo, passagens e chegadas, e serve a API do passageiro (REST + SSE) a partir de um contrato OpenAPI.

**Architecture:** Módulos `network`, `ingestion`, `live`, `passenger`, `platform`, `shared` e `api` (código gerado), sob `pt.emlinha`, verificados por `ApplicationModules.verify()`. As posições entram por adaptadores e viram o evento em lote `PositionsReported`. O `live` mantém o estado em memória e grava o histórico no PostgreSQL + PostGIS. O `passenger` implementa as interfaces geradas do `api/openapi.yaml`.

**Tech Stack:** Java 21, Spring Boot 4.2.0 (Spring Framework 7.1, Spring Security 7.2, Jackson 3.1), Spring Modulith 2.2.0 (BOM), PostgreSQL 16 + PostGIS 3.5, Flyway 12 (gerido pelo Boot), JdbcClient, openapi-generator-maven-plugin 7.28.0, gtfs-realtime-bindings 0.2.0, protobuf-java 4.37.0, commons-csv 1.14.1, JUnit 5, Testcontainers 2.0.5. Versões confirmadas no Maven Central em 2026-12-15 ([[0008-spring-boot-4]]).

**Spec:** `docs/superpowers/specs/2026-12-15-em-linha-v1-design.md` (ler junto com este plano). Os planos 2 (app Flutter) e 3 (infraestrutura/deploy) vêm depois deste.

## Global Constraints

- Código, identificadores, comentários, mensagens de exceção e logs **em inglês**.
- Clean Code e SOLID; sem over-engineering. Sem Redis, Kafka ou JPA.
- Nunca adicionar o trailer `Co-Authored-By` nos commits (um hook bloqueia).
- Docker tem de estar a correr para os testes de integração (Testcontainers, imagem `postgis/postgis:16-3.5-alpine`).
- **Spring Boot 4 / Jackson 3:** a API do Jackson está em `tools.jackson.*` (não `com.fasterxml.jackson.*`); os starters são modulares (`spring-boot-starter-webmvc`, não `-web`; o Flyway exige `spring-boot-starter-flyway`); os testes de fatia vêm dos starters `-test` de cada módulo. Antes de usar uma API do Spring Boot 4, do Spring Modulith 2, do Spring Security 7 ou do Testcontainers 2, **consultar o context7** em vez de escrever de memória.
- Regras de GTFS, das fontes portuguesas e de frescura: **skill `referencia-gtfs`** (`.claude/skills/referencia-gtfs/SKILL.md`).
- SQL espacial: **skill `postgis`** (oficial da equipa PostGIS, `.claude/skills/postgis/SKILL.md`). Exemplo: vizinho mais próximo com `order by a <-> b limit 1`, nunca `min(ST_Distance)`. **Exceção decidida:** este projeto **fixa o tipo** das colunas (`geography(Point,4326)`, `geography(LineString,4326)`), contra a sugestão da skill, para a base rejeitar dados errados.
- Os módulos só se acedem pela API pública (pacote raiz do módulo) ou por eventos; `ApplicationModules.verify()` tem de passar em todas as tasks.
- IDs públicos na API: `{operatorSlug}:{gtfsId}` (ex.: `mobilis:L3`).
- Frescura de posição: aceitar `observedAt` em `[now − 120 s, now + 30 s]`. Veículo sem posição há mais de 120 s sai do estado ao vivo.
- SSE: no máximo 1 atualização a cada 5 s por veículo e por stream.
- `position_log` particionada por dia, com retenção de 30 dias. `stop_passage` sem limpeza.
- Fonte parada: alerta quando uma fonte de tempo real ativa está há mais de 5 min sem posições.
- Prefixo da API: `/api/v1`. Erros em `application/problem+json`.
- Chave de API das fontes: hash SHA-256 na base, comparação em tempo constante, header `X-Api-Key`.
- O deslocamento de calendário para dev (`emlinha.network.dev-calendar-shift`) é `false` por omissão e nunca ativo em produção.
- Migrações V1/V2 antigas são apagadas; a base começa numa V1 nova. Não há compatibilidade com os endpoints antigos.

## Review Focus

1. **Viagem referida pela fonte que não existe no feed ativo** (feed filtrado, feed desatualizado): o veículo aparece sem viagem, com a confiança reduzida, sem exceção. → teste na Task 10.
2. **GTFS sem `shapes.txt` e/ou sem `shape_dist_traveled`:** gera-se o shape a partir das paragens e calcula-se a distância. → teste na Task 4.
3. **Fonte indisponível, resposta inválida ou feed não FULL_DATASET:** o estado anterior mantém-se até expirar, conta como rejeição e gera um único log WARN, nunca uma stack trace por ciclo. → teste na Task 8.
4. **Viagens depois da meia-noite (`25:10:00`) e fonte sem `start_date`:** a data de serviço resolve-se para o dia operacional certo. → teste na Task 6.
5. **Cliente SSE que desliga, ou bbox absurdo:** o emitter é removido (sem fuga de memória) e um bbox com mais de 0,5° em lat ou lon é rejeitado com 400. → teste na Task 14.

---

## Estrutura de ficheiros

```
api/openapi.yaml                                  contrato (fonte de verdade)
src/main/java/pt/emlinha/
  EmLinhaApplication.java
  shared/            GeoPoint, PublicId, Confidence, Polyline, PolylineCodec
  api/               package-info.java (módulo OPEN para o código gerado em pt.emlinha.api[.model])
  platform/          SecurityConfig, ProblemDetailsAdvice
  network/           NetworkCatalog, Schedules, SourceRegistry (APIs), records públicos, NetworkVersionActivated
    internal/gtfs/   GtfsReader, GtfsFeed
    internal/        NetworkImporter, NetworkRepository, StaticFeedScheduler, SourceBootstrap,
                     SchedulesIndex, Timetable (portado), JdbcNetworkCatalog, ServiceCalendar
  ingestion/         PositionReport, PositionsReported, ArrivalEstimate, ArrivalEstimatesReported
    internal/        GtfsRealtimePoller, VehiclePositionsParser, TripUpdatesParser,
                     PositionValidator, IngestController, ApiKeyAuthenticationFilter
  live/              LiveQueries (API), VehicleState, StopArrivals, LastPassage, VehicleStateChanged,
                     VehicleRemoved, StopPassageDetected
    internal/        VehicleTracker, ShapeMatcher, PassageDetector, DelayEstimator, LiveRegistry,
                     LivePipeline, PositionLogWriter, StopPassageRepository, PartitionMaintenance,
                     ArrivalCalculator, LiveQueriesService, SourceHealth
  passenger/internal/ NetworkController, StopController, LineController, VehicleController,
                     JourneyController, VehicleStreamHub, ApiMapper
src/main/resources/application.yml
src/main/resources/db/migration/V1__network_live_schema.sql
src/test/java/pt/emlinha/...                      espelha os pacotes; PostgisTestcontainer partilhado
scripts/push-positions-example.sh                 demonstração de push para a RDL
```

Ficheiros removidos: todo o `src/main/java/pt/emlinha/{adapter,catalog,journey,tracking}`, as migrações V1/V2 antigas e os testes antigos. A lógica de `journey/Timetable.java` e `adapter/TimetableReader.java` é **portada** nas Tasks 4 e 6, e os cenários de `JourneyTest` passam para os testes da Task 6.

---

### Task 1: Esqueleto do projeto e verificação de módulos

**Files:**
- Modify: `pom.xml` (reformatado, uma dependência por bloco)
- Modify: `compose.yaml` (remover `redis`; `api` ganha `JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=75`)
- Modify: `Dockerfile` (copiar `api/`), `.dockerignore` (acrescentar `!api/` e `!api/**`)
- Delete: `src/main/java/pt/emlinha/{Application.java,adapter,catalog,journey,tracking}`, `src/main/resources/application.properties`, `src/main/resources/db/migration/V1__schema.sql`, `V2__vehicle_progress.sql`, `src/test/java/pt/emlinha/**`
- Create: `src/main/java/pt/emlinha/EmLinhaApplication.java`, `package-info.java` em `shared`, `api`, `platform`, `network`, `ingestion`, `live`, `passenger`
- Create: `src/main/resources/application.yml`
- Create: `src/test/java/pt/emlinha/ModularityTest.java`, `src/test/java/pt/emlinha/PostgisTestcontainer.java`

**Interfaces:**
- Produces: `PostgisTestcontainer` (`@TestConfiguration(proxyBeanMethods = false)` com `@Bean @ServiceConnection org.testcontainers.postgresql.PostgreSQLContainer`, a classe não genérica do Testcontainers 2, na imagem `postgis/postgis:16-3.5-alpine`, compatível com `postgres`), importado com `@Import(PostgisTestcontainer.class)` por todos os testes de integração.

- [ ] **Step 1:** Apagar os ficheiros listados. O código antigo continua acessível para as Tasks 4 e 6 com `git show fff6372:src/main/java/pt/emlinha/journey/Timetable.java` (e o mesmo para `adapter/TimetableReader.java` e `src/test/java/pt/emlinha/adapter/JourneyTest.java`).
- [ ] **Step 2:** `pom.xml`: parent `spring-boot-starter-parent` **4.2.0**, Java 21. Importar `spring-modulith-bom` **2.2.0**. Dependências: `spring-boot-starter-webmvc`, `spring-boot-starter-jdbc`, `spring-boot-starter-flyway`, `spring-boot-starter-security`, `spring-boot-starter-security-oauth2-resource-server`, `spring-boot-starter-actuator`, `spring-boot-starter-validation`, `spring-modulith-starter-core`, `spring-modulith-starter-jdbc`, `postgresql`, `flyway-database-postgresql`, `commons-csv` 1.14.1, `gtfs-realtime-bindings` 0.2.0, `protobuf-java` 4.37.0, `micrometer-registry-prometheus`. Teste: `spring-boot-starter-test`, `spring-boot-starter-webmvc-test`, `spring-boot-starter-security-test`, `spring-boot-testcontainers`, `org.testcontainers:testcontainers-postgresql`, `org.testcontainers:testcontainers-junit-jupiter` (versões do BOM do Boot, 2.0.5), `spring-modulith-starter-test`. Remover `spring-boot-starter-data-redis` e `springdoc`. Confirmar no context7 que não falta nenhum starter `-test` usado pelas fatias de teste (`@WebMvcTest`).
- [ ] **Step 3:** `application.yml` com: datasource (`${DB_URL:jdbc:postgresql://localhost:5432/transit}`, `${DB_USER:transit}`, `${DB_PASSWORD}`), `spring.threads.virtual.enabled: true`, `spring.modulith.events.jdbc.schema-initialization.enabled: false` (a tabela vem do Flyway na Task 3), `server.error.include-message: never`, `management.endpoints.web.exposure.include: health,prometheus`, e o bloco `emlinha:` vazio com `network.dev-calendar-shift: false`.
- [ ] **Step 4:** Escrever `ModularityTest`:
```java
@Test void modulesRespectBoundaries() { ApplicationModules.of(EmLinhaApplication.class).verify(); }
```
- [ ] **Step 5:** `mvn -q test -Dtest=ModularityTest`. Esperado: PASS (módulos vazios).
- [ ] **Step 6:** `docker compose config -q` (com `.env` presente). Esperado: sem erros, sem serviço `redis`.
- [ ] **Step 7:** Commit `chore: reset backend skeleton for modular monolith`.

---

### Task 2: Tipos partilhados e geometria

**Files:**
- Create: `src/main/java/pt/emlinha/shared/{GeoPoint,PublicId,Confidence,Polyline,PolylineCodec}.java`
- Test: `src/test/java/pt/emlinha/shared/{PolylineTest,PolylineCodecTest,PublicIdTest}.java`

**Interfaces:**
- Produces:
  - `record GeoPoint(double lat, double lon)`: o construtor valida `|lat| ≤ 90`, `|lon| ≤ 180`; `double distanceMeters(GeoPoint other)` (haversine, R = 6 371 000).
  - `record PublicId(String operator, String localId)`: `static PublicId parse(String)` (separa no **primeiro** `:`; lança `IllegalArgumentException` se faltar), `String value()`.
  - `record Confidence(double value)`: em `[0,1]`; `Confidence times(double factor)`.
  - `final class Polyline`: `Polyline(List<GeoPoint>)` (≥ 2 pontos), `double lengthMeters()`, `Projection project(GeoPoint p)` com `record Projection(double alongMeters, double offsetMeters)`, `GeoPoint pointAt(double alongMeters)` (limitado a `[0, length]`).
  - `final class PolylineCodec`: `static String encode(List<GeoPoint>)` (Google Encoded Polyline, precisão 5).

- [ ] **Step 1:** Testes:
```java
// Polyline num L: (39.0,-9.0) → (39.0,-8.99) → (39.01,-8.99)
@Test void projectsOntoNearestSegment() {
  var p = line.project(new GeoPoint(39.0001, -8.995));
  assertEquals(432.1, p.alongMeters(), 2.0); // metade de (39,-9)→(39,-8.99) ≈ 864,2 m
  assertEquals(11.1, p.offsetMeters(), 1.0);
}
@Test void projectionBeyondEndClampsToLength() { assertEquals(line.lengthMeters(), line.project(new GeoPoint(39.02,-8.99)).alongMeters(), 0.5); }
@Test void pointAtRoundTripsWithProject() { var g = line.pointAt(1500); assertEquals(1500, line.project(g).alongMeters(), 1.0); }
@Test void encodesGoogleReferenceExample() {
  assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", PolylineCodec.encode(List.of(
      new GeoPoint(38.5,-120.2), new GeoPoint(40.7,-120.95), new GeoPoint(43.252,-126.453))));
}
@Test void publicIdSplitsOnFirstColon() { assertEquals(new PublicId("cm","1503_0:x"), PublicId.parse("cm:1503_0:x")); }
```
- [ ] **Step 2:** Correr `mvn -q test -Dtest='Polyline*Test,PublicIdTest'`. Esperado: FAIL (classes inexistentes).
- [ ] **Step 3:** Implementar. A projeção usa uma aproximação equiretangular local por segmento (x = Δlon·cos(latMédia)·R, y = Δlat·R): precisão suficiente à escala urbana, sem dependências.
- [ ] **Step 4:** Correr os testes. Esperado: PASS.
- [ ] **Step 5:** Commit `feat(shared): add geo value types and polyline projection`.

---

### Task 3: Esquema da base (V1)

**Files:**
- Create: `src/main/resources/db/migration/V1__network_live_schema.sql`
- Test: `src/test/java/pt/emlinha/SchemaMigrationTest.java`

**Interfaces:**
- Produces as tabelas da secção 6 do spec. Nomes de colunas fixos para as tasks seguintes:
  - `operator(id bigserial pk, slug text unique not null, name text not null, kind text not null check (kind in ('PUBLIC','PRIVATE')))`
  - `source(id bigserial pk, operator_id fk, slug text unique not null, type text not null check (type in ('GTFS_STATIC','GTFS_RT','FLEET_GPS','DRIVER_APP','PASSENGER')), trust numeric(3,2) not null, config jsonb not null default '{}', api_key_hash text, enabled boolean not null default true)`
  - `feed_version(id bigserial pk, operator_id fk, source_id fk, digest text not null, imported_at timestamptz not null default now(), active boolean not null default false)`, com índice único parcial `(operator_id) where active`
  - `route(feed_version_id, gtfs_id, short_name, long_name, route_type int, color, text_color, pk(feed_version_id,gtfs_id))`
  - `stop(feed_version_id, gtfs_id, name, location geography(Point,4326), parent_station, pk(...))` + índice GiST em `location`
  - `shape(feed_version_id, gtfs_id, path geography(LineString,4326), length_m double precision, pk(...))`
  - `trip(feed_version_id, gtfs_id, route_gtfs_id, service_id, shape_gtfs_id, headsign, direction_id int, pk(...))`
  - `stop_time(feed_version_id, trip_gtfs_id, stop_sequence int, stop_gtfs_id, arrival_s int, departure_s int, shape_dist_m double precision, pickup boolean, drop_off boolean, pk(feed_version_id,trip_gtfs_id,stop_sequence))`
  - `calendar(feed_version_id, service_id, monday..sunday boolean, start_date date, end_date date, pk(...))`, `calendar_date(feed_version_id, service_id, date date, added boolean, pk(feed_version_id,service_id,date))`
  - Todas as tabelas da rede com `feed_version_id references feed_version on delete cascade`.
  - `vehicle(id bigserial pk, operator_id fk, label text)`, `vehicle_source_ref(vehicle_id fk, source_id fk, external_ref text, pk(source_id, external_ref))`
  - `position_log(vehicle_id bigint, observed_at timestamptz not null, location geography(Point,4326) not null, source_id bigint, trip_gtfs_id text, service_date date, along_m double precision, confidence numeric(3,2)) partition by range (observed_at)`, com índice `(vehicle_id, observed_at)`
  - `stop_passage(id bigserial pk, vehicle_id bigint, operator_id bigint, route_gtfs_id text, trip_gtfs_id text, service_date date, stop_gtfs_id text, stop_sequence int, passed_at timestamptz, delay_s int, source_id bigint)`, com índice `(operator_id, stop_gtfs_id, passed_at desc)`
  - A tabela `event_publication` do Spring Modulith (DDL oficial do `spring-modulith-events-jdbc` para PostgreSQL, copiada para esta migração).

- [ ] **Step 1:** Teste de integração (`@SpringBootTest`, `@Import(PostgisTestcontainer.class)`) que verifica, via `JdbcClient` em `information_schema.tables`, a existência de `operator`, `source`, `feed_version`, `route`, `stop`, `shape`, `trip`, `stop_time`, `calendar`, `calendar_date`, `vehicle`, `vehicle_source_ref`, `position_log`, `stop_passage` e `event_publication`, e que `position_log` é particionada (`select relkind from pg_class where relname='position_log'` = `'p'`).
- [ ] **Step 2:** Correr. Esperado: FAIL.
- [ ] **Step 3:** Escrever a migração (`create extension if not exists postgis;` no topo).
- [ ] **Step 4:** Correr `mvn -q test -Dtest='SchemaMigrationTest,ModularityTest'`. Esperado: PASS.
- [ ] **Step 5:** Commit `feat(db): add network and live schema`.

---

### Task 4: Leitor de GTFS

**Files:**
- Create: `src/main/java/pt/emlinha/network/internal/gtfs/{GtfsReader,GtfsFeed}.java`
- Test: `src/test/java/pt/emlinha/network/internal/gtfs/GtfsReaderTest.java`, `src/test/java/pt/emlinha/network/GtfsZipFixture.java` (helper que escreve ZIPs a partir de strings CSV, como o `JourneyTest` antigo)

**Interfaces:**
- Produces:
  - `record GtfsFeed(String timezone, List<Route> routes, List<Stop> stops, List<Shape> shapes, List<Trip> trips, List<StopTime> stopTimes, List<Calendar> calendars, List<CalendarDate> calendarDates)`, com records aninhados que espelham as colunas da Task 3 (`StopTime.shapeDistMeters` sempre preenchido; `Shape.points` como `List<GeoPoint>`).
  - `static GtfsFeed GtfsReader.read(Path zip, Set<String> routeFilter)`: com o filtro vazio importa tudo; senão mantém só as rotas com `route_id` no filtro, e as viagens, horários, paragens usadas e shapes delas.
  - `static String GtfsReader.digest(Path zip)`: SHA-256 em hexadecimal.

- [ ] **Step 1:** Testes (todos com ZIPs da `GtfsZipFixture`):
  - `readsTripAfterMidnight`: `24:05:00` → `arrival_s == 86700`.
  - `stripsUtf8Bom`: cabeçalho com BOM lido como `route_id`.
  - `generatesShapeFromStopsWhenShapesMissing` (**Review Focus 2**): sem `shapes.txt`, a viagem recebe um shape sintético `"gen:" + trip_id` com os pontos das paragens por ordem.
  - `computesShapeDistWhenMissing` (**Review Focus 2**): sem `shape_dist_traveled`, `shapeDistMeters` é igual à projeção da paragem no shape (tolerância de 1 m) e é não decrescente na viagem.
  - `convertsShapeDistUnitsToMeters`: quando `shape_dist_traveled` existe, recalcula pela projeção (as unidades GTFS variam por produtor) e ignora o valor original.
  - `routeFilterKeepsOnlySelectedRoutes`: filtro `{"r1"}` → só as viagens, paragens e shapes de `r1`.
  - `skipsFrequencyBasedTrips`: viagens em `frequencies.txt` são ignoradas (comportamento atual).
  - `interpolatesBlankIntermediateTimes`: paragens a 0, 500 e 1000 m com horas `08:00:00`, vazio e `08:10:00` → a do meio fica com `08:05:00` (interpolação por `shapeDistMeters`). Se só uma de arrival/departure estiver preenchida, copia-se para a outra. Isto substitui o comportamento antigo de descartar estas linhas (ver skill `referencia-gtfs`).
  - `defaultsTimezoneToLisbon` quando `agency.txt` não tem timezone.
- [ ] **Step 2:** Correr. Esperado: FAIL.
- [ ] **Step 3:** Implementar, portando o parsing CSV de `TimetableReader` (commons-csv, remoção do BOM, `location_type` em `{"", "0"}` para paragens, `pickup_type`/`drop_off_type`). Limite de tamanho por tabela: 512 MB descomprimidos (`IOException` acima disso).
- [ ] **Step 4:** Correr. Esperado: PASS.
- [ ] **Step 5:** Commit `feat(network): read GTFS feeds with shapes and route filter`.

---

### Task 5: Importação, ativação atómica e fontes

**Files:**
- Create: `src/main/java/pt/emlinha/network/{SourceRegistry,Source,SourceType,NetworkVersionActivated}.java`
- Create: `src/main/java/pt/emlinha/network/internal/{NetworkImporter,NetworkRepository,StaticFeedScheduler,SourceBootstrap,SourcesProperties}.java`
- Modify: `src/main/resources/application.yml` (secção `emlinha.sources` de exemplo, comentada)
- Test: `src/test/java/pt/emlinha/network/internal/{NetworkImporterIT,SourceBootstrapIT}.java`

**Interfaces:**
- Consumes: `GtfsReader.read/digest` (Task 4), schema (Task 3).
- Produces:
  - `enum SourceType { GTFS_STATIC, GTFS_RT, FLEET_GPS, DRIVER_APP, PASSENGER }`
  - `record Source(long id, String slug, String operatorSlug, SourceType type, Confidence trust, tools.jackson.databind.JsonNode config)`
  - `interface SourceRegistry { List<Source> enabled(SourceType type); Optional<Source> bySlug(String slug); Optional<Source> byApiKeyHash(String sha256Hex); }`
  - `record NetworkVersionActivated(String operatorSlug, long feedVersionId)`: publicado depois do commit da ativação.
  - `@ConfigurationProperties("emlinha.sources")` como lista de `{slug, operator:{slug,name,kind}, type, trust, config (map), apiKeySha256 (opcional)}`. O `SourceBootstrap` faz upsert no arranque (por `slug`).
  - Config de `GTFS_STATIC`: `{"url": "...", "file": "...", "routeFilter": [...]}` (exatamente um de `url` ou `file`).

- [ ] **Step 1:** Testes de integração:
  - `importsAndActivatesNewVersion`: importar um ZIP leva a `feed_version.active = true` para o operador, contagens de linhas certas e um `NetworkVersionActivated` publicado (usar `@RecordApplicationEvents`/`AssertablePublishedEvents` do Modulith).
  - `reimportOfSameDigestIsSkipped`: o mesmo ficheiro duas vezes produz 1 `feed_version`.
  - `failedImportKeepsPreviousVersionActive`: ZIP corrompido → a versão anterior continua ativa, sem evento, um log WARN e nenhuma exceção a sair do scheduler.
  - `activationIsAtomic`: depois do 2.º import, só uma linha `active` por operador e a versão antiga é apagada.
  - `bootstrapUpsertsConfiguredSources`: duas fontes no YAML → 2 linhas em `source`; correr o bootstrap 2× continua a dar 2.
- [ ] **Step 2:** Correr. Esperado: FAIL.
- [ ] **Step 3:** Implementar:
  - `NetworkImporter.importFeed(Source source, Path zip)`: digest; se igual ao da versão ativa → sair. Senão, numa transação: inserir `feed_version` (inativa), carregar as tabelas por `COPY ... FROM STDIN` (`PGConnection.getCopyAPI()`), desativar a antiga, ativar a nova, apagar a antiga, e publicar o evento.
  - `StaticFeedScheduler`: `@Scheduled(cron = "0 0 4 * * *", zone = "Europe/Lisbon")` e também no `ApplicationReadyEvent`. Para cada fonte `GTFS_STATIC` ativa: descarregar a `url` com `java.net.http.HttpClient` (timeout de 60 s, ficheiro temporário) ou usar o `file`, e chamar o importer. Uma fonte com falha não impede as outras.
- [ ] **Step 4:** Correr `mvn -q test -Dtest='NetworkImporterIT,SourceBootstrapIT,ModularityTest'`. Esperado: PASS.
- [ ] **Step 5:** Commit `feat(network): import GTFS with atomic activation and source bootstrap`.

---

### Task 6: Índice de horários e API pública da rede

**Files:**
- Create: `src/main/java/pt/emlinha/network/{NetworkCatalog,Schedules,LineSummary,LineDetail,StopSummary,OperatorSummary,TripPlan,ScheduledCall,Journey}.java`
- Create: `src/main/java/pt/emlinha/network/internal/{SchedulesIndex,Timetable,ServiceCalendar,JdbcNetworkCatalog}.java`
- Test: `src/test/java/pt/emlinha/network/internal/{TimetableTest,ServiceCalendarTest,SchedulesIndexIT}.java`

**Interfaces:**
- Consumes: `NetworkVersionActivated` (Task 5), tabelas da rede.
- Produces:
  - `interface NetworkCatalog { List<OperatorSummary> operators(); List<StopSummary> stops(String operatorSlug); List<LineSummary> lines(String operatorSlug); Optional<LineDetail> line(PublicId lineId); }`
  - `record OperatorSummary(String slug, String name, String kind, List<Integer> routeTypes)`; `record StopSummary(PublicId id, String name, GeoPoint location, List<PublicId> lineIds)`; `record LineSummary(PublicId id, String shortName, String longName, int routeType, String color, String textColor)`; `record LineDetail(LineSummary line, List<Direction> directions)` com `record Direction(int directionId, String headsign, List<StopSummary> stops, List<GeoPoint> shape)`. Por cada `direction_id` usa-se o padrão de paragens da viagem mais frequente.
  - `interface Schedules`:
    - `Optional<TripPlan> trip(String operatorSlug, String tripGtfsId)`; `record TripPlan(PublicId tripId, PublicId lineId, String headsign, Polyline shape, List<TripStop> stops)` com `record TripStop(String stopGtfsId, int sequence, int arrivalSeconds, int departureSeconds, double alongMeters)`.
    - `Optional<LocalDate> resolveServiceDate(String operatorSlug, String tripGtfsId, Instant observedAt)`: o dia operacional (de hoje−1 a hoje+1, no fuso do feed) em que a viagem corre e cujo intervalo `[primeira partida − 30 min, última chegada + 30 min]` contém `observedAt`; se mais de um contiver, escolhe-se o de ponto médio mais próximo de `observedAt`.
    - `Instant toInstant(String operatorSlug, LocalDate serviceDate, int secondsSinceServiceMidnight)`: regra "meio-dia − 12 h" no fuso do feed.
    - `List<ScheduledCall> callsAt(PublicId stopId, Instant from, Instant to)`; `record ScheduledCall(PublicId tripId, PublicId lineId, String headsign, LocalDate serviceDate, int stopSequence, Instant scheduledArrival, Instant scheduledDeparture, String lastStopName)`.
    - `List<Journey> journeys(PublicId from, @Nullable PublicId to, Instant now)`: comportamento do `Timetable.find` atual (até 40 viagens diretas em 24 h), sem TripUpdates.
  - `SchedulesIndex` mantém um `Timetable` imutável por operador num `ConcurrentHashMap`, reconstruído no `NetworkVersionActivated` (`@ApplicationModuleListener`) e no arranque.
  - `ServiceCalendar.runs(String serviceId, LocalDate date)`: calendário + exceções. Com `emlinha.network.dev-calendar-shift=true` e `date` depois da última `end_date` do feed, avalia `date.minusWeeks(ceil(diasDepoisDoFim / 7.0))` (preserva o dia da semana).

- [ ] **Step 1:** Testes unitários (`TimetableTest`, portando os cenários do `JourneyTest` antigo, com `NOW = 2026-12-15T00:01:00Z`):
  - `tripAfterMidnightBelongsToPreviousServiceDay` (**Review Focus 4**): serviço só em `20261214`, partida `24:05:00` → `callsAt` em `NOW` devolve a chamada com `serviceDate = 2026-12-14` e `scheduledDeparture = 2026-12-15T00:05:00Z`.
  - `resolveServiceDateWithoutStartDate` (**Review Focus 4**): `observedAt = 2026-12-15T00:10:00Z` resolve para `2026-12-14`.
  - `exceptionRemovesService`: `calendar_dates` com tipo 2 em `20261215` → nenhuma chamada nesse dia.
  - `journeysKeepCurrentBehaviour`: os três asserts de `afterMidnight()` do `JourneyTest` antigo.
  - `dstTransitionUsesNoonMinusTwelve`: em `2026-03-29` (mudança de hora em Lisboa), `toInstant(...,"08:00:00")` = `2026-03-29T07:00:00Z`.
  - `ServiceCalendarTest.devShiftPreservesWeekday`: feed termina em `2025-12-28` (domingo); com o shift, `runs(svc, 2026-12-15)` é igual a `runs(svc, 2025-12-23)` (terça; 352 dias após o fim → ceil(352/7) = 51 semanas para trás); com o shift desligado → `false`.
- [ ] **Step 2:** Teste de integração `SchedulesIndexIT`: importar o fixture, `NetworkCatalog.line(mobilis:r1)` devolve as direções com as paragens ordenadas e o shape; `stops("mobilis")` devolve `lineIds`.
- [ ] **Step 3:** Correr. Esperado: FAIL.
- [ ] **Step 4:** Implementar, portando o `Timetable` (índices `departures` por paragem e `journeys` por viagem, regra meio-dia − 12 h).
- [ ] **Step 5:** Correr `mvn -q test -Dtest='TimetableTest,ServiceCalendarTest,SchedulesIndexIT,ModularityTest'`. Esperado: PASS.
- [ ] **Step 6:** Commit `feat(network): add schedule index and network catalog API`.

---

### Task 7: Contrato OpenAPI, geração e erros

**Files:**
- Create: `api/openapi.yaml`
- Create: `src/main/java/pt/emlinha/api/package-info.java` (`@ApplicationModule(type = ApplicationModule.Type.OPEN)`)
- Create: `src/main/java/pt/emlinha/platform/ProblemDetailsAdvice.java`
- Modify: `pom.xml` (plugin `openapi-generator-maven-plugin` 7.28.0)
- Test: `src/test/java/pt/emlinha/platform/ProblemDetailsAdviceTest.java`

**Interfaces:**
- Produces (geradas em `pt.emlinha.api` / `pt.emlinha.api.model`, `generatorName=spring`, `interfaceOnly=true`, `useSpringBoot4=true`, `useJackson3=true` (o gerador rejeita Jackson 3 sem `useSpringBoot4`; é incompatível com `openApiNullable`), `useTags=true`, `skipDefaultInterface=true`, `openApiNullable=false`, `useBeanValidation=true`, `dateLibrary=java8`):
  - Tag `network` → `NetworkApi`: `GET /api/v1/operators` → `List<Operator>`; `GET /api/v1/networks/{operator}/stops` → `List<Stop>`; `GET /api/v1/networks/{operator}/lines` → `List<Line>`.
  - Tag `lines` → `LinesApi`: `GET /api/v1/lines/{lineId}` → `LineDetail`; `GET /api/v1/lines/{lineId}/vehicles` → `List<Vehicle>`.
  - Tag `stops` → `StopsApi`: `GET /api/v1/stops/{stopId}/arrivals` → `StopArrivals`.
  - Tag `vehicles` → `VehiclesApi`: `GET /api/v1/vehicles?bbox=` → `List<Vehicle>`.
  - Tag `journeys` → `JourneysApi`: `GET /api/v1/journeys?from=&to=` → `List<Journey>`.
  - Tag `ingest` → `IngestApi`: `POST /api/v1/ingest/positions` (body `PositionBatch`, `maxItems: 1000`, security scheme `apiKey` em header `X-Api-Key`) → 202.
  - Os streams SSE (`/api/v1/lines/{lineId}/vehicles/stream`, `/api/v1/vehicles/stream?bbox=`) são documentados com `text/event-stream` e o schema `VehicleEvent`, mas **excluídos da geração** (`x-` vendor extension + `openapiGeneratorIgnoreList` ou ficheiro `.openapi-generator-ignore`). São implementados à mão na Task 14.
  - Schemas: `Operator{id,name,kind,routeTypes[]}`, `Stop{id,name,lat,lon,lineIds[]}`, `Line{id,operatorId,shortName,longName,routeType,color,textColor}`, `LineDetail{line, directions[{directionId,headsign,stops[Stop],shape:string(encoded polyline)}]}`, `Arrival{tripId,lineId,lineShortName,routeType,destination,expectedAt,scheduledAt,status:enum[LIVE,SCHEDULED],delaySeconds?,dataAgeSeconds?}`, `LastPassage{lineId,passedAt,delaySeconds?}`, `StopArrivals{stopId, arrivals[Arrival], lastPassages[LastPassage]}`, `Vehicle{id,operatorId,lineId?,tripId?,lat,lon,bearing?,observedAt,ageSeconds,confidence,nextStopId?,delaySeconds?,progressMeters?}`, `VehicleEvent{type:enum[vehicle,vehicle-removed], vehicle?, vehicleId}`, `Journey{lineId,name,routeType,destination,departure,arrival,live,arrivalLive,delayMinutes}`, `PositionBatch{positions[{vehicleRef,lat,lon,observedAt,bearing?,speed?,routeRef?,tripRef?,serviceDate?}]}`, `Problem` (RFC 9457).
  - `bbox` como string `minLon,minLat,maxLon,maxLat`.
- Produces: `ProblemDetailsAdvice` (`@RestControllerAdvice`): `IllegalArgumentException` e erros de validação → 400; `NoSuchElementException` → 404; sempre `application/problem+json`, sem stack trace nem mensagem interna além do `detail` seguro.

- [ ] **Step 1:** Escrever `api/openapi.yaml` com o acima e validar a geração com `mvn -q generate-sources`. Esperado: `target/generated-sources/openapi/src/main/java/pt/emlinha/api/NetworkApi.java` existe; não há classe para os streams.
- [ ] **Step 2:** Teste `ProblemDetailsAdviceTest` (`@WebMvcTest` com um controller de teste que lança `IllegalArgumentException`) → status 400, `Content-Type: application/problem+json`, `$.title` presente.
- [ ] **Step 3:** Correr. Esperado: FAIL. Implementar. Correr com `ModularityTest`. Esperado: PASS.
- [ ] **Step 4:** Commit `feat(api): add OpenAPI contract with server code generation`.

---

### Task 8: Ingestão GTFS-RT (pull)

**Files:**
- Create: `src/main/java/pt/emlinha/ingestion/{PositionReport,PositionsReported,ArrivalEstimate,ArrivalEstimatesReported}.java`
- Create: `src/main/java/pt/emlinha/ingestion/internal/{GtfsRealtimePoller,VehiclePositionsParser,TripUpdatesParser,PositionValidator,IngestionMetrics}.java`
- Test: `src/test/java/pt/emlinha/ingestion/internal/{VehiclePositionsParserTest,PositionValidatorTest,GtfsRealtimePollerTest}.java`, `src/test/resources/gtfs-rt/carris-vehicles-sample.pb` (gravado da API real no Step 1)

**Interfaces:**
- Consumes: `SourceRegistry.enabled(GTFS_RT)` (Task 5).
- Produces:
  - `record PositionReport(String vehicleRef, GeoPoint position, Instant observedAt, @Nullable String routeRef, @Nullable String tripRef, @Nullable LocalDate serviceDate, @Nullable Integer stopSequence, @Nullable String stopRef, @Nullable Double bearing, @Nullable Double speed)`
  - `record PositionsReported(long sourceId, String sourceSlug, String operatorSlug, Confidence confidence, Instant receivedAt, List<PositionReport> positions)`: **um evento por lote**, publicado numa transação (registo de publicação do Modulith).
  - `record ArrivalEstimate(String tripRef, @Nullable LocalDate serviceDate, @Nullable Integer stopSequence, @Nullable String stopRef, @Nullable Instant arrival, @Nullable Integer delaySeconds, boolean skipped)`; `record ArrivalEstimatesReported(long sourceId, String operatorSlug, Instant feedTime, Set<String> cancelledTrips, List<ArrivalEstimate> estimates)`.
  - `PositionValidator.filter(String sourceSlug, List<PositionReport>, Instant now)` → `List<PositionReport>`: aplica a janela de frescura das Global Constraints, descarta coordenadas inválidas e `observedAt` ≤ ao último aceite **para o mesmo veículo da mesma fonte**, e conta as rejeições por motivo.
  - Config de `GTFS_RT`: `{"vehiclePositionsUrl": "...", "tripUpdatesUrl": "...?", "intervalSeconds": 20, "routeFilter": [...]}`.

- [ ] **Step 1:** Gravar a amostra: `curl -sf https://api.carrismetropolitana.pt/v2/vehicles.pb -o src/test/resources/gtfs-rt/carris-vehicles-sample.pb`. Inspecionar que campos as entidades trazem (`trip_id`, `route_id`, `stop_id`, `current_stop_sequence`, `start_date`) e registar o resultado num comentário no topo de `VehiclePositionsParserTest`. A documentação só confirma `trip_id`, `route_id` e `stop_id` no JSON.
- [ ] **Step 2:** Testes:
  - `parsesRecordedCarrisSample`: a amostra é lida sem exceção e ≥ 1 posição tem `tripRef` não nulo.
  - `rejectsNonFullDataset`: feed `DIFFERENTIAL` → `IOException`.
  - `usesHeaderTimestampWhenVehicleHasNone`.
  - `validatorDropsStaleFutureAndRegressing`: com `now`, descarta `now−121s`, `now+31s` e um segundo report do mesmo veículo com `observedAt` anterior.
  - `routeFilterDropsOtherRoutes`.
  - `pollerKeepsRunningWhenSourceFails` (**Review Focus 3**): `HttpClient` falso que devolve 500 e depois lixo → nenhum evento publicado, `emlinha.positions.rejected{reason="fetch"}` incrementado, **um** WARN por transição OK→falha (não um por ciclo), e o ciclo seguinte com sucesso publica.
  - `tripUpdatesParserReadsCancellationAndDelay`: portar o cenário `change(cancelled)` do `JourneyTest` antigo para `ArrivalEstimatesReported`.
- [ ] **Step 3:** Correr. Esperado: FAIL.
- [ ] **Step 4:** Implementar. O `GtfsRealtimePoller` agenda cada fonte com o seu `intervalSeconds` (um `ScheduledExecutorService` com threads virtuais, criado no `ApplicationReadyEvent`), limita a resposta a 16 MB, e as métricas vão para o Micrometer: `emlinha.positions.accepted`, `emlinha.positions.rejected{source,reason}`, `emlinha.source.last_success{source}`.
- [ ] **Step 5:** Correr `mvn -q test -Dtest='VehiclePositionsParserTest,PositionValidatorTest,GtfsRealtimePollerTest,ModularityTest'`. Esperado: PASS.
- [ ] **Step 6:** Commit `feat(ingestion): poll GTFS-RT vehicle positions and trip updates`.

---

### Task 9: Ingestão por push e segurança

**Files:**
- Create: `src/main/java/pt/emlinha/ingestion/internal/{IngestController,ApiKeyAuthenticationFilter,SourcePrincipal}.java`
- Create: `src/main/java/pt/emlinha/platform/SecurityConfig.java`
- Test: `src/test/java/pt/emlinha/ingestion/internal/IngestControllerIT.java`, `src/test/java/pt/emlinha/platform/SecurityConfigIT.java`

**Interfaces:**
- Consumes: `IngestApi` (Task 7), `SourceRegistry.byApiKeyHash` (Task 5), `PositionValidator` e o evento `PositionsReported` (Task 8).
- Produces: `IngestController implements IngestApi`. Converte `PositionBatch` em `PositionsReported` com a `Source` autenticada e devolve 202.
- `SecurityConfig`: `GET /api/v1/**` permitAll; `POST /api/v1/ingest/**` exige `SourcePrincipal` (filtro de chave); `/actuator/health/**` e `/actuator/prometheus` permitAll (o Caddy bloqueia `/actuator/prometheus` externamente, no Plano 3); tudo o resto `denyAll`; CSRF desligado; sessão stateless. Um segundo `SecurityFilterChain` para `/api/v1/operator/**` com `oauth2ResourceServer(jwt)`, ativo só com `@ConditionalOnProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri")` (preparado, inativo na v1).
- O filtro calcula o SHA-256 do header `X-Api-Key`, procura a fonte e compara com `MessageDigest.isEqual`. Só fontes `enabled` de tipo `FLEET_GPS`, `DRIVER_APP` ou `PASSENGER`.

- [ ] **Step 1:** Testes:
  - `validKeyAccepts202AndPublishesEvent`.
  - `missingOrWrongKeyIs401`.
  - `keyOfDisabledSourceIs401`.
  - `batchOver1000Is400`.
  - `getEndpointsArePublic` (`GET /api/v1/operators` → não 401).
  - `unknownPathsAreDenied` (`DELETE /api/v1/operators` → 403/405, nunca 2xx).
- [ ] **Step 2:** Correr. Esperado: FAIL. Implementar. Correr com `ModularityTest`. Esperado: PASS.
- [ ] **Step 3:** Commit `feat(ingestion): accept pushed positions authenticated by source API key`.

---

### Task 10: Rastreador do veículo (domínio puro)

**Files:**
- Create: `src/main/java/pt/emlinha/live/{VehicleState,VehicleStateChanged,VehicleRemoved,StopPassageDetected}.java`
- Create: `src/main/java/pt/emlinha/live/internal/{VehicleTracker,ShapeMatcher,PassageDetector,DelayEstimator,TrackedVehicle}.java`
- Test: `src/test/java/pt/emlinha/live/internal/{ShapeMatcherTest,PassageDetectorTest,DelayEstimatorTest,VehicleTrackerTest}.java`

**Interfaces:**
- Consumes: `Schedules.trip`, `resolveServiceDate`, `toInstant` (Task 6); `PositionReport` (Task 8); `Polyline` (Task 2).
- Produces:
  - `record VehicleState(String vehicleId, String operatorSlug, @Nullable PublicId lineId, @Nullable PublicId tripId, @Nullable LocalDate serviceDate, GeoPoint position, @Nullable Double bearing, Instant observedAt, Confidence confidence, @Nullable Double progressMeters, @Nullable Integer delaySeconds, @Nullable String nextStopGtfsId, long sourceId)`. O `vehicleId` público é `{operatorSlug}:{vehicle.id}`.
  - `record VehicleStateChanged(VehicleState state)`, `record VehicleRemoved(String vehicleId, String operatorSlug, @Nullable PublicId lineId, GeoPoint lastPosition)`, `record StopPassageDetected(String vehicleId, String operatorSlug, PublicId lineId, PublicId tripId, LocalDate serviceDate, String stopGtfsId, int stopSequence, Instant passedAt, @Nullable Integer delaySeconds, long sourceId)`.
  - `VehicleTracker.track(@Nullable TrackedVehicle previous, PositionReport report, String operatorSlug, Confidence sourceTrust, long sourceId, Schedules schedules)` → `TrackingResult(TrackedVehicle next, VehicleState state, List<StopPassageDetected> passages)`. É uma função pura: sem estado, sem I/O.
- Regras (do spec 5.3–5.5):
  - Viagem: `tripRef` + `schedules.trip(...)`; data de serviço = `report.serviceDate` ou `resolveServiceDate`. Se o `tripRef` não existir no feed ativo (**Review Focus 1**) → sem viagem, `lineId` pelo `routeRef` se existir, confiança × 0,5. Sem `tripRef` nem `routeRef` → sem linha e confiança × 0,5.
  - Encaixe: `shape.project(position)`; `offsetMeters > 100` → fora da rota: mantém o `progress` anterior e a confiança × 0,7. Regressões de `progress` até 50 m são ignoradas (ruído de GPS); maiores, com a mesma viagem, também se ignoram (progresso nunca desce dentro de uma viagem).
  - Atraso: hora programada no `progress` = interpolação linear entre a `departure` da última paragem com `alongMeters ≤ progress` e a `arrival` da seguinte; `delay = observedAt − toInstant(serviceDate, interpolado)`, arredondado ao segundo.
  - Passagem: para cada paragem com `prev.progress < stop.alongMeters ≤ progress`, a passagem acontece em `passedAt` interpolado linearmente no tempo entre as duas observações; `delay = passedAt − toInstant(serviceDate, stop.arrival)`.
  - `nextStopGtfsId` = primeira paragem com `alongMeters > progress`.

- [ ] **Step 1:** Testes (viagem sintética: 3 paragens a 0, 1000 e 2000 m de um shape reto, partidas 08:00, 08:05 e 08:10):
  - `delayIsZeroWhenOnSchedule`: em 500 m às 08:02:30 → `delaySeconds == 0`.
  - `delayIsPositiveWhenLate`: em 500 m às 08:04:30 → `120`.
  - `detectsPassageBetweenObservations`: 900 m às 08:04:00, depois 1100 m às 08:05:00 → 1 passagem na paragem 2, `passedAt = 08:04:30`, `delay = −30`.
  - `noPassageWhenProgressRegressesSlightly`.
  - `offRouteKeepsProgressAndLowersConfidence`.
  - `unknownTripShownWithoutTrip` (**Review Focus 1**): `tripRef="ghost"` → `tripId == null`, confiança = trust × 0,5, sem exceção.
  - `noRefsMeansNoLine`.
- [ ] **Step 2:** Correr. Esperado: FAIL. Implementar. Correr. Esperado: PASS.
- [ ] **Step 3:** Commit `feat(live): track vehicles against trip shapes with delay and passage detection`.

---

### Task 11: Execução ao vivo e persistência

**Files:**
- Create: `src/main/java/pt/emlinha/live/internal/{LiveRegistry,LivePipeline,PositionLogWriter,StopPassageRepository,PartitionMaintenance,VehicleResolver}.java`
- Test: `src/test/java/pt/emlinha/live/internal/{LivePipelineIT,PartitionMaintenanceIT}.java`

**Interfaces:**
- Consumes: `PositionsReported` (Task 8), `VehicleTracker` (Task 10), schema (Task 3).
- Produces:
  - `LivePipeline`: `@ApplicationModuleListener on(PositionsReported)`. Para cada report: `VehicleResolver.resolve(sourceId, operatorSlug, vehicleRef)` → `vehicle.id` (cria `vehicle` e `vehicle_source_ref` na primeira vez; cache em memória), corre o tracker, atualiza o `LiveRegistry`, publica `VehicleStateChanged` e `StopPassageDetected` (eventos **em memória**, consumidos com `@EventListener`, sem registo de publicação), e grava o lote em `position_log` e `stop_passage`.
  - `LiveRegistry`: `ConcurrentHashMap<String, TrackedVehicle>`. `Collection<VehicleState> onLine(PublicId)`, `Collection<VehicleState> inBox(double minLon, double minLat, double maxLon, double maxLat)`, `Optional<VehicleState> byTrip(PublicId tripId, LocalDate serviceDate)`. Um sweeper `@Scheduled(fixedDelay = 10_000)` remove os veículos com `observedAt < now − 120 s` e publica `VehicleRemoved`.
  - `PartitionMaintenance`: `@Scheduled(cron = "0 10 0 * * *")` e no arranque. Cria partições diárias `position_log_YYYYMMDD` para hoje e os 2 dias seguintes (idempotente) e faz drop das com mais de 30 dias.
  - `StopPassageRepository.lastPassages(String operatorSlug, String stopGtfsId, Instant since)` → `List<StopPassageDetected>` (o mais recente por linha).

- [ ] **Step 1:** Testes de integração:
  - `positionsBecomeLiveStateAndHistory`: importar o fixture, publicar `PositionsReported` com 2 posições do mesmo veículo a cruzar uma paragem → `LiveRegistry.onLine` tem 1 veículo com `delaySeconds`, `position_log` tem 2 linhas e `stop_passage` tem 1 (usar `Scenario` do Modulith ou `await`).
  - `sameVehicleRefFromSameSourceReusesVehicle`.
  - `sweeperRemovesStaleVehiclesAndPublishesRemoval`.
  - `partitionsCreatedAheadAndOldOnesDropped`: criar à mão uma partição de há 31 dias; depois de correr → já não existe, e as de hoje+2 existem.
- [ ] **Step 2:** Correr. Esperado: FAIL. Implementar. Correr com `ModularityTest`. Esperado: PASS.
- [ ] **Step 3:** Commit `feat(live): maintain live registry and persist position history and passages`.

---

### Task 12: Consultas ao vivo e cálculo de chegadas

**Files:**
- Create: `src/main/java/pt/emlinha/live/{LiveQueries,StopArrivals,ArrivalView,LastPassageView}.java`
- Create: `src/main/java/pt/emlinha/live/internal/{LiveQueriesService,ArrivalCalculator,EstimatesStore}.java`
- Test: `src/test/java/pt/emlinha/live/internal/{ArrivalCalculatorTest,LiveQueriesServiceIT}.java`

**Interfaces:**
- Consumes: `Schedules.callsAt` (Task 6), `LiveRegistry` e `StopPassageRepository` (Task 11), `ArrivalEstimatesReported` (Task 8).
- Produces:
  - `interface LiveQueries { List<VehicleState> vehiclesOnLine(PublicId lineId); List<VehicleState> vehiclesInBox(double minLon, double minLat, double maxLon, double maxLat); StopArrivals arrivals(PublicId stopId, Instant now); }`
  - `record StopArrivals(PublicId stopId, List<ArrivalView> arrivals, List<LastPassageView> lastPassages)`; `record ArrivalView(ScheduledCall call, Instant expectedAt, boolean live, @Nullable Integer delaySeconds, @Nullable Long dataAgeSeconds)`; `record LastPassageView(PublicId lineId, Instant passedAt, @Nullable Integer delaySeconds)`.
  - `EstimatesStore`: guarda o último `ArrivalEstimatesReported` por operador, válido por 120 s depois do `feedTime`.
- Regras de `arrivals` (spec 5.4), janela `callsAt(stop, now − 5 min, now + 90 min)`, máximo de 20 resultados ordenados por `expectedAt`:
  1. Estimativa explícita fresca para (viagem, data, sequência | paragem): cancelada ou `skipped` → excluir; senão `expectedAt` = `arrival` ou programado + `delaySeconds`, `live = true`.
  2. Veículo ao vivo nessa viagem e data: se `progress` já passou a paragem → excluir (já passou); senão `expectedAt = scheduledArrival + delaySeconds`, `live = true`, `dataAgeSeconds = now − observedAt`.
  3. Senão: programado, `live = false`.
  - Excluir as chamadas com `expectedAt < now`.
  - `lastPassages` = `StopPassageRepository.lastPassages(..., now − 2 h)`.

- [ ] **Step 1:** `ArrivalCalculatorTest` (unidade, com dobles): `explicitEstimateWins`, `liveVehicleDelayApplied`, `vehicleAlreadyPastStopExcludesCall`, `cancelledTripExcluded`, `scheduledWhenNoLiveData`, `staleEstimatesIgnoredAfter120s`.
- [ ] **Step 2:** `LiveQueriesServiceIT`: veículo atrasado 120 s → a chegada à paragem seguinte vem `live` com `+120`, e depois de passar a paragem aparece em `lastPassages`.
- [ ] **Step 3:** Correr. Esperado: FAIL. Implementar. Correr com `ModularityTest`. Esperado: PASS.
- [ ] **Step 4:** Commit `feat(live): compute stop arrivals from estimates, live delay and schedule`.

---

### Task 13: API REST do passageiro

**Files:**
- Create: `src/main/java/pt/emlinha/passenger/internal/{NetworkController,LineController,StopController,VehicleController,JourneyController,ApiMapper,BoundingBox}.java`
- Test: `src/test/java/pt/emlinha/passenger/internal/PassengerApiIT.java`

**Interfaces:**
- Consumes: `NetworkApi`, `LinesApi`, `StopsApi`, `VehiclesApi`, `JourneysApi` (Task 7); `NetworkCatalog`, `Schedules` (Task 6); `LiveQueries` (Task 12).
- Produces:
  - `BoundingBox.parse(String)` → `record BoundingBox(double minLon, double minLat, double maxLon, double maxLat)`. Lança `IllegalArgumentException` (→ 400) se tiver formato inválido, `min > max` ou extensão `> 0.5°` em lat ou lon (**Review Focus 5**, usado também na Task 14).
  - `ApiMapper`: dos records de domínio para os modelos gerados. A shape sai pela `PolylineCodec.encode`. `ageSeconds = now − observedAt`.

- [ ] **Step 1:** Teste de integração com o fixture importado e um veículo publicado:
  - `operatorsListed`.
  - `stopsOfNetworkIncludeLineIds`.
  - `lineDetailHasEncodedShapePerDirection`.
  - `arrivalsMarkLiveAndScheduled` (`$.arrivals[0].status == "LIVE"`, `$.arrivals[1].status == "SCHEDULED"`).
  - `unknownLineIs404Problem`.
  - `malformedIdIs400Problem` (`lineId=semdoispontos`).
  - `bboxTooLargeIs400`.
  - `vehiclesInBboxIncludeVehiclesWithoutLine`.
- [ ] **Step 2:** Correr. Esperado: FAIL. Implementar. Correr com `ModularityTest`. Esperado: PASS.
- [ ] **Step 3:** Commit `feat(passenger): implement REST API from OpenAPI contract`.

---

### Task 14: Streams SSE

**Files:**
- Create: `src/main/java/pt/emlinha/passenger/internal/{VehicleStreamController,VehicleStreamHub,Subscription}.java`
- Test: `src/test/java/pt/emlinha/passenger/internal/{VehicleStreamHubTest,VehicleStreamIT}.java`

**Interfaces:**
- Consumes: `VehicleStateChanged`, `VehicleRemoved` (Task 10/11), `BoundingBox`, `ApiMapper` (Task 13).
- Produces:
  - `GET /api/v1/lines/{lineId}/vehicles/stream` e `GET /api/v1/vehicles/stream?bbox=` → `SseEmitter` (timeout de 30 min; o cliente reconecta). Eventos `event: vehicle` com `data` = `VehicleEvent` JSON e `event: vehicle-removed`. Comentário `: ping` a cada 15 s.
  - `VehicleStreamHub`: `@EventListener` nos eventos ao vivo. Entrega às subscrições da linha ou cujo bbox contém a posição. Throttle por (subscrição, veículo) de 5 s, mas um `vehicle-removed` passa sempre. Numa `IOException`, `onCompletion`, `onTimeout` ou `onError`, a subscrição é removida.
  - Limite de 2 000 subscrições simultâneas; acima disso → 503 problem.

- [ ] **Step 1:** `VehicleStreamHubTest` (unidade, com emitter falso):
  - `throttlesSameVehicleWithin5s`.
  - `removalBypassesThrottle`.
  - `bboxSubscriptionReceivesOnlyInsideBox`.
  - `failedSendRemovesSubscription` (**Review Focus 5**): o emitter lança `IOException` → `hub.subscriptionCount() == 0`.
- [ ] **Step 2:** `VehicleStreamIT` (servidor real em porta aleatória, cliente `HttpClient` a ler o stream): depois de publicar `VehicleStateChanged` chega um `event: vehicle` com o `vehicleId`; ao fechar o cliente, a contagem volta a 0 em até 20 s.
- [ ] **Step 3:** Correr. Esperado: FAIL. Implementar. Correr com `ModularityTest`. Esperado: PASS.
- [ ] **Step 4:** Commit `feat(passenger): stream live vehicles over SSE with per-vehicle throttling`.

---

### Task 15: Observabilidade e fontes paradas

**Files:**
- Create: `src/main/java/pt/emlinha/live/internal/SourceHealth.java` (HealthIndicator `sources` + gauge)
- Test: `src/test/java/pt/emlinha/live/internal/SourceHealthTest.java`

**Interfaces:**
- Consumes: `PositionsReported` (para registar a última receção por fonte), `SourceRegistry.enabled(...)` para os tipos de tempo real.
- Produces: gauge `emlinha.source.last_position_age_seconds{source}`; o HealthIndicator `sources` fica `DOWN` com detalhe `{slug: ageSeconds}` quando alguma fonte de tempo real ativa está há mais de 300 s sem posições (ou nunca recebeu, passados 300 s do arranque); um único log WARN `Source {slug} silent for {n}s` na transição para parada e um INFO na recuperação.

- [ ] **Step 1:** Testes com `Clock` falso:
  - `upWhenAllSourcesRecent`.
  - `downAfter300sSilence`.
  - `warnLoggedOncePerTransition` (usar `OutputCaptureExtension`).
- [ ] **Step 2:** Correr. Esperado: FAIL. Implementar. Correr. Esperado: PASS.
- [ ] **Step 3:** Commit `feat(live): report stale realtime sources via health and metrics`.

---

### Task 16: Ligação das fontes reais, demo de push e verificação ponta a ponta

**Files:**
- Modify: `src/main/resources/application.yml` (perfil `dev` com as fontes)
- Modify: `compose.yaml` (`SPRING_PROFILES_ACTIVE`, volume `./feeds:/app/feeds:ro`), `README.md` (substituir as instruções antigas por: arrancar, fontes, push de exemplo)
- Create: `scripts/push-positions-example.sh`
- Modify: `docs/04-arquitetura/visao-geral.md`, `docs/08-backlog/pendencias.md`, `docs/06-reunioes/` (nova nota da sessão de implementação)
- Test: `src/test/java/pt/emlinha/EndToEndIT.java`

**Interfaces:**
- Consumes: tudo o que veio antes.
- Fontes do perfil `dev`:
  - `mobilis-gtfs`: operador `{slug: mobilis, name: MOBILIS Leiria, kind: PUBLIC}`, `GTFS_STATIC`, trust 1.0, `url: https://files.mobilitydatabase.org/tld-7877/tld-7877-202510190038/tld-7877-202510190038.zip`, e `emlinha.network.dev-calendar-shift: true` só neste perfil.
  - `cp-gtfs`: operador `{slug: cp, name: CP, kind: PUBLIC}`, `GTFS_STATIC`, `file: /app/feeds/cp/gtfs.zip` (o programador descarrega-o à mão do Transitland, feed `f-eyc-cp`) e `routeFilter` com as rotas da Linha do Oeste (preencher depois de inspecionar o `routes.txt`).
  - `cm-gtfs`: operador `{slug: cm, name: Carris Metropolitana, kind: PUBLIC}`, `GTFS_STATIC`, `url: https://api.carrismetropolitana.pt/v2/gtfs`, `routeFilter` com 3 a 5 `route_id` escolhidos da amostra gravada na Task 8 (os que tiverem mais veículos).
  - `cm-rt`: `GTFS_RT`, trust 0.9, `vehiclePositionsUrl: https://api.carrismetropolitana.pt/v2/vehicles.pb`, `intervalSeconds: 20`, o mesmo `routeFilter`. A Carris Metropolitana não documenta um feed TripUpdates: as chegadas `live` vêm do atraso do veículo (spec 5.4, regra 2).
  - `demo-push`: operador `{slug: demo, name: Demo Frota, kind: PRIVATE}`, `FLEET_GPS`, trust 0.8, `apiKeySha256: ${DEMO_PUSH_KEY_SHA256}`.
- `scripts/push-positions-example.sh`: lê `API_URL` e `API_KEY` do ambiente e envia a cada 5 s um `PositionBatch` com 1 veículo a avançar ao longo de uma lista fixa de coordenadas no centro de Leiria. Serve para mostrar à RDL o formato da integração.

- [ ] **Step 1:** `EndToEndIT` (perfil de teste com fixtures locais e um servidor HTTP falso que serve um `.pb` gerado no teste): arranque → import → poll → `GET /api/v1/lines/{id}/vehicles` devolve o veículo → `GET /stops/{id}/arrivals` traz uma chegada `LIVE` → o SSE recebe `vehicle`.
- [ ] **Step 2:** Correr `mvn -q verify`. Esperado: BUILD SUCCESS com todos os testes, incluindo `ModularityTest`.
- [ ] **Step 3:** Verificação manual: `docker compose up --build -d`; depois de ~1 min, `curl -s localhost:8080/api/v1/operators` lista `mobilis`, `cp` (se o ficheiro existir), `cm` e `demo`; `curl -s "localhost:8080/api/v1/lines/cm:<route_id>/vehicles"` devolve veículos com `ageSeconds < 60`; `curl -sN localhost:8080/api/v1/lines/cm:<route_id>/vehicles/stream` mostra eventos; `curl -s localhost:8080/actuator/health` → `UP`. Correr o script de push e ver o veículo `demo` em `/api/v1/vehicles?bbox=-8.82,39.73,-8.78,39.76`.
- [ ] **Step 4:** Atualizar o vault: `visao-geral.md` (módulos reais: `platform`, `api`), `pendencias.md` (marcar o que foi feito; acrescentar "escolher as linhas de demonstração da Carris Metropolitana" se ainda faltar), nota de sessão. Se alguma decisão do spec mudou durante a implementação, criar uma ADR nova.
- [ ] **Step 5:** Commit `feat: wire real sources, push demo script and end-to-end test`.
