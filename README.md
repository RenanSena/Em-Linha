# Em Linha

Acompanhamento em tempo real de autocarros e comboios, a começar por Leiria. Este repositório contém o backend (Spring Boot 4.2, Java 21, PostgreSQL com PostGIS) e a app Flutter em `mobile/`. Contrato da API: [`api/openapi.yaml`](api/openapi.yaml). Decisões, arquitetura e backlog: vault Obsidian em [`docs/`](docs/00%20-%20In%C3%ADcio.md).

## Pré-requisitos

- Docker Engine com Compose v2
- OpenSSL e `sha256sum` (para gerar as chaves)
- Para desenvolver: JDK 21, Maven 3.9 e Docker ativo (os testes usam Testcontainers)

## Arrancar

Na raiz do repositório crie o ficheiro `.env` (já está no `.gitignore` e o Compose lê-o automaticamente):

```sh
umask 077
echo "DB_PASSWORD=$(openssl rand -hex 32)" > .env   # guardar: tem de ser a mesma enquanto existir o volume
docker compose up --build -d
docker compose logs -f api
```

A API fica em `http://localhost:8080` (apenas no próprio computador). Contrato da API: [`api/openapi.yaml`](api/openapi.yaml). Parar: `docker compose down` (mantém a base de dados; `-v` apaga o volume).

A importação inicial do GTFS da Carris Metropolitana demora cerca de 1 minuto.

### Variáveis de ambiente

| Variável | Obrigatória | Descrição |
|---|---|---|
| `DB_PASSWORD` | sim | Palavra-passe do PostgreSQL. |
| `DEMO_PUSH_KEY_SHA256` | não | SHA-256 (hex minúsculo) da chave de API da fonte `demo-push`. Vazia ou inválida: a fonte é desativada no arranque. |
| `SPRING_PROFILES_ACTIVE` | não | Por omissão `dev` (liga as fontes reais abaixo). |

Nunca guardar chaves nem hashes no repositório.

## Fontes (perfil `dev`)

| Fonte | Tipo | Origem |
|---|---|---|
| `mobilis-gtfs` | GTFS estático (MOBILIS Leiria) | Mobility Database. O ficheiro publicado é um modelo vazio, por isso ainda não há linhas. |
| `cp-gtfs` | GTFS estático (CP) | Ficheiro local `feeds/cp/gtfs.zip` (ver abaixo). |
| `cm-gtfs` | GTFS estático (Carris Metropolitana) | `https://api.carrismetropolitana.pt/v2/gtfs`, filtrado por 4 linhas de demonstração. |
| `cm-rt` | GTFS-RT (posições) | `https://api.carrismetropolitana.pt/v2/vehicles.pb`, a cada 20 s. Sem TripUpdates: as chegadas `LIVE` vêm do atraso do veículo. |
| `demo-push` | Push de frota (`FLEET_GPS`) | `POST /api/v1/ingest/positions` com a chave de API. |

### Ficheiro da CP

O GTFS da CP é descarregado à mão do Transitland (feed `f-eyc-cp`) para `feeds/cp/gtfs.zip`. O diretório `feeds/` é montado só de leitura no contentor. Sem o ficheiro, a aplicação regista um aviso e continua com as outras fontes. O `routeFilter` da CP (Linha do Oeste) ainda está por preencher em `application.yml`.

### Chave do push de demonstração

A chave tem de ter pelo menos 128 bits aleatórios, porque a procura é pelo SHA-256 sem sal. O hash deve ser hexadecimal **em minúsculas** (o arranque normaliza, mas um valor que não seja 64 caracteres hexadecimais desativa a fonte).

```sh
DEMO_KEY="$(openssl rand -hex 32)"     # 256 bits; é o que se dá ao operador. Não ir para o .env
echo "DEMO_PUSH_KEY_SHA256=$(printf %s "$DEMO_KEY" | sha256sum | cut -d' ' -f1)" >> .env
docker compose up -d api               # só o hash chega ao servidor
```

PowerShell (Windows PowerShell 5.1 ou superior; o hash é escrito em hexadecimal minúsculo):

```powershell
$bytes = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$key = -join ($bytes | ForEach-Object { $_.ToString('x2') })   # é o que se dá ao operador. Não ir para o .env
$hash = -join ([Security.Cryptography.SHA256]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes($key)) | ForEach-Object { $_.ToString('x2') })
Add-Content .env "DEMO_PUSH_KEY_SHA256=$hash"
```

Com `DEMO_PUSH_KEY_SHA256` vazio ou removido, o arranque desativa a fonte `demo-push` e apaga o hash guardado: a chave antiga deixa de funcionar.

### Push de exemplo

Mostra ao operador o formato da integração: um veículo a andar pelo centro de Leiria, um lote a cada 5 s.

```sh
API_URL=http://localhost:8080 API_KEY="$DEMO_KEY" ./scripts/push-positions-example.sh
curl -s "localhost:8080/api/v1/vehicles?bbox=-8.82,39.73,-8.78,39.76"
```

O corpo é um `PositionBatch` (`{"positions":[{"vehicleRef","lat","lon","observedAt"}]}`) com o cabeçalho `X-Api-Key`.

## Endpoints principais

| Pedido | Descrição |
|---|---|
| `GET /api/v1/operators` | Operadores com rede importada. |
| `GET /api/v1/networks/{operator}/lines` e `/stops` | Linhas e paragens. |
| `GET /api/v1/lines/{lineId}/vehicles` | Veículos de uma linha (ex.: `cm:[A2L1N]4602_0`, com `[` e `]` codificados). |
| `GET /api/v1/lines/{lineId}/vehicles/stream` | SSE com eventos `vehicle` e `vehicle-removed`. |
| `GET /api/v1/vehicles?bbox=minLon,minLat,maxLon,maxLat` | Veículos numa caixa. `/api/v1/vehicles/stream` é a versão SSE. |
| `GET /api/v1/stops/{stopId}/arrivals` | Próximas chegadas (`LIVE` ou `SCHEDULED`) e últimas passagens. |
| `GET /api/v1/journeys?from=...` | Próximas partidas (`to` é opcional). |

## Saúde

| Endpoint | Para quê |
|---|---|
| `GET /actuator/health/liveness` | Vivacidade: usado pelo healthcheck do contentor. Nunca depende das fontes externas. |
| `GET /actuator/health/readiness` | Pronto para receber tráfego. |
| `GET /actuator/health` | Agregado, inclui o indicador `sources`: fica `DOWN` se uma fonte `GTFS_RT` ou `FLEET_GPS` estiver calada há mais de 300 s. Serve para alertas, não para reiniciar. |
| `GET /actuator/prometheus` | Métricas, incluindo `emlinha.source.last_position_age_seconds`. |

## Desenvolvimento e testes

```sh
mvn verify          # unitários e integração (Testcontainers), incluindo EndToEndIT e ModularityTest
cd mobile && flutter pub get && flutter analyze && flutter test
```

O `EndToEndIT` percorre o pipeline todo sem rede externa: importa um GTFS de teste, faz polling de um GTFS-RT servido localmente, consulta REST e SSE e confirma que uma fonte calada põe o health agregado em `DOWN` sem afetar a liveness.
