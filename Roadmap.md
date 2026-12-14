# Plano de entrega
Cada etapa exige testes verdes antes de iniciar a seguinte. Repetir testes anteriores quando o código partilhado mudar.

1. Núcleo de catálogo e seguimento. Testar ZIP, CSV, protobuf, resolução de viagem e validade temporal em JUnit 5.
2. Persistência, ingestão periódica e API. Aplicar Flyway em PostGIS com Testcontainers, testar importação, consulta HTTP, Redis, Swagger e validar Compose.
3. Flutter Android e iOS. Testar seleção de linha, atualização e estados sem dados. Executar análise estática.
4. Verificação integrada local e manual de operação. Repetir suites e verificar empacotamento.

## Condições externas para lançamento
Formalizar direitos e canais de entrega com operadores portugueses, comparar posições com veículos em circulação, medir latência e disponibilidade, testar dispositivos Android e iOS físicos, assinar builds e concluir revisão de segurança e privacidade antes da distribuição.

## Versão 3
5. Horários e viagens diretas por operador, com calendários, modos de transporte, previsões GTFS Realtime e atrasos. Testar exceções de serviço, meia-noite, sentido, cancelamentos e expiração.
6. Pesquisa de paragens, proximidade por GPS, favoritos persistentes, tema escuro, avisos locais e planeamento no Flutter. Testar permissão recusada, favoritos, escolha do destino e tema.
7. Validar API, executar testes de regressão, experimentar a demonstração web e empacotar.

## Versão 4
8. Cruzar a viagem e paragem de VehiclePositions com o calendário e TripUpdates. Testar horários, cancelamentos e ausência de correspondência.
9. Animar apenas transições entre leituras compatíveis, seguir um veículo e apresentar distância e chegada no mapa. Validar em ecrãs móveis e largos.
