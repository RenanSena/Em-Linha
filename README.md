# Em Linha

Primeira versão para consulta de posições de veículos em Portugal. Ver [arquitetura](Arquitetura.md), [modelo](Modelo.md) e [plano](Roadmap.md).

## Ambiente local

Requer Docker Engine com Compose v2. A partir da raiz, numa shell com OpenSSL, execute

```sh
umask 077
test -f .env || echo "DB_PASSWORD=$(openssl rand -hex 32)" > .env
docker compose config -q
docker compose up --build -d
docker compose logs -f api
```

Conservar a mesma palavra-passe enquanto existir o volume. Para parar use `docker compose down`. O Compose é para desenvolvimento. PostgreSQL e Redis ficam na rede interna. Swagger está em http://localhost:8080/swagger-ui/index.html e OpenAPI em http://localhost:8080/v3/api-docs.

## Ligar fontes

Cada diretório feeds/<fonte>/ representa um operador ou uma rede. Usar até 60 caracteres ASCII minúsculos, números, hífen ou sublinhado. Conceder leitura ao UID 10001 e acesso aos diretórios. Sem ficheiros, a lista fica vazia.

* gtfs.zip deve conter routes.txt e trips.txt em UTF-8 na raiz, no máximo 64 MB descomprimidos por tabela. A identificação da fonte deve manter-se estável. Ao atualizar o ZIP preservar uma nova data de modificação.
* vehicles.pb deve ser protobuf GTFS Realtime FULL_DATASET de VehiclePositions, até 16 MB, com timestamp de cabeçalho, coordenadas e route_id ou trip_id correspondente. O identificador apresentado é o da entidade no feed. A hora da posição recorre ao cabeçalho quando ausente.
* Um processo externo autorizado deve descarregar e verificar os ficheiros e substituí-los por renomeação atómica no mesmo volume. A aplicação lê a cada 15 s. Manter relógios sincronizados. Remover o diretório suspende importações mas mantém o catálogo na base. Posições expiram em 120 s. A cache de linhas dura até 30 s.

Consultar `GET /api/lines` e usar os campos source e id codificados como parâmetros em `GET /api/vehicles?source=...&line=...`. Resposta limitada às 500 observações mais recentes da linha. Linhas desconhecidas e falta de posições devolvem lista vazia.

## Desenvolvimento e testes

JDK 21, Maven 3.9, Docker ativo, Flutter 3.32.8 com Dart 3.8.1. As amostras são criadas apenas em testes.

```sh
mvn verify
cd mobile
flutter pub get
flutter analyze
flutter test
flutter run --dart-define=API_URL=http://10.0.2.2:8080
```

O último comando destina-se ao emulador Android local. Para iOS usar macOS com Xcode, CocoaPods e uma origem HTTPS acessível. Configurar API_URL com a origem HTTPS sem caminho em todas as versões de distribuição. A ação de mapa abre o site externo OpenStreetMap com as coordenadas do veículo.

## Antes da exploração comercial

Configurar o fornecimento autorizado dos feeds e monitorizar atrasos, rejeições, métricas e falhas. Validar o mapeamento de identificadores com cada fonte. O serviço ainda não distingue uma interrupção do operador de uma linha sem veículos. Rever versões e vulnerabilidades, substituir o utilizador administrativo do Compose por contas separadas de migração e execução, configurar TLS, quotas no gateway, cópias de segurança e assinatura das aplicações. Não há chaves, contratos de dados nem serviços pagos incluídos.

## Interface e cartografia

Use Pesquisar para filtrar linhas pelo nome ou operador. Toque num veículo para o centrar e na seta para abrir a posição no OpenStreetMap. A versão móvel inclui uma base cartográfica estática da zona central de Lisboa. Fora da cobertura, use a ligação externa de cada veículo. A vista geral pode omitir veículos fora do enquadramento. A lista inclui as posições devolvidas pela API. O mapa não infere trajetos a partir de posições. A secção Viagens apresenta as chegadas com base nos horários ou previsões do operador.

Mapa produzido a partir de dados [© contribuidores do OpenStreetMap](https://www.openstreetmap.org/copyright), sob ODbL 1.0, via [OpenFreeMap](https://openfreemap.org/) e [OpenMapTiles](https://openmaptiles.org/). Tipografia Manrope sob SIL Open Font License, incluída em mobile/assets/OFL.txt. A demonstração web com percursos ilustrativos é separada da distribuição móvel.

## Horários e viagens da versão 3

O ZIP deve incluir agency.txt, stops.txt, stop_times.txt, trips.txt com service_id, routes.txt com route_type e calendar.txt ou calendar_dates.txt. O nome da fonte corresponde ao diretório. Fornecer updates.pb com GTFS Realtime TripUpdates FULL_DATASET atualizado no mesmo diretório. O ficheiro é opcional. A validade do cabeçalho é de 120 segundos. Sem dados recentes apresentam-se horários programados. A indicação de atraso usa minutos completos de desvio na partida.

GET /api/stops?source=... devolve as paragens da fonte. GET /api/journeys?source=...&from=...&to=... procura até 40 viagens diretas nas próximas 24 horas. Omitir to para consultar as próximas partidas. A chegada usa a previsão específica, o atraso global indicado ou a hora programada. Não são calculados transbordos, percursos a pé, serviços por frequência nem passagens sem horas. Os avisos de atraso dependem de TripUpdates. Não há integração com mensagens editoriais ServiceAlerts. Validar o consumo de memória com os ZIP reais antes de ativar cada rede.

### Utilização móvel

No mapa selecione uma linha da rede desejada. Abra Viagens, escolha a origem ou toque no alvo para ordenar as paragens por distância em linha reta. O GPS é opcional e as coordenadas do utilizador não são enviadas à API. Sem destino são apresentadas partidas. Selecione também um destino para obter tempos de chegada. A estrela da paragem guarda um atalho em Viagens. As linhas guardadas aparecem em Favoritos. O ícone de lua alterna o tema. As preferências ficam no dispositivo.

Enquanto Viagens estiver aberto, as partidas são atualizadas de 20 em 20 segundos e os novos atrasos aparecem no ecrã. O sino agenda um aviso local aproximadamente dois minutos antes da chegada. Cada novo aviso substitui o anterior. Requer permissão, não se reajusta automaticamente e pode ser adiado pelo sistema ou perdido ao reiniciar o dispositivo. O navegador só demonstra a hora do aviso. Validar o agendamento, permissões e comportamento com ecrã bloqueado em Android e iOS antes de publicar.

## V4 · Seguimento no mapa

Toque num veículo para o seguir ou use o botão de enquadramento para alternar a vista. Os botões + e − ajustam a escala. O painel identifica o veículo e a próxima paragem comunicada pelo operador, com distância em linha reta desde a posição recebida. O alvo GPS permite alternar para a distância até à localização do utilizador no momento do pedido. A localização fica em memória apenas durante a vista. A previsão continua a referir-se à paragem.

A API mantém os campos anteriores e acrescenta trip, mode e next. Quando há correspondência por viagem e sequência ou paragem única, next inclui stop, arrival e live. O horário usa o calendário da rede e admite até três horas de antecedência. Sem dados suficientes a hora é omitida ou nula. As posições GTFS são consultadas a cada 20 segundos. O marcador interpola durante 1,6 s entre leituras compatíveis e depois fica imóvel. A animação não comprova o trajeto efetivo. A prévia web, separada do projeto móvel, usa trajetos ilustrativos, animação contínua e tempos simulados. A cartografia integrada mantém a cobertura limitada ao centro de Lisboa. Outras frotas exigem uma fonte autorizada de posições e identificadores estáveis.
