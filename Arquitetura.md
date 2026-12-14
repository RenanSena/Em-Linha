# Em Linha | Arquitetura e decisões

O primeiro produto permite escolher uma linha e acompanhar veículos com posição publicada pelo operador. A cobertura depende dos acordos de reutilização e da disponibilidade de VehiclePositions. A versão 3 acrescenta horários, viagens diretas e previsões quando disponíveis. Bilhética e transbordos ficam fora desta versão.

Flutter → HTTPS GET /api/lines e /api/vehicles → serviços Java → portas de persistência → PostgreSQL/PostGIS. Redis guarda uma cópia temporária das linhas. Um só processo Spring Boot e uma única unidade de implantação permitem transações locais. O cliente nunca contacta a base de dados.

## Fronteiras
* Catálogo importa routes.txt e trips.txt de um ZIP GTFS Schedule por operador. Expõe a identificação de linhas por viagem.
* Seguimento recebe snapshots completos GTFS Realtime protobuf. Resolve a linha diretamente ou por viagem. Descarta posições antigas e impede regressão temporal. Uma falha de ingestão preserva o último estado válido até expirar.
* Consulta combina o catálogo e posições recentes. A interface mostra a hora da medição e distingue ausência de dados de falhas de ligação.

Cada módulo concentra regras em Java puro. As portas definem os contratos usados pelos casos de uso. Adaptadores externos tratam HTTP, JDBC, ficheiros e cache. A configuração Spring liga as implementações. As dependências apontam para o núcleo. A API pública só permite leitura. A escrita é exclusiva do processo de ingestão.

## Operação e segurança
O operador entrega ficheiros por volume de leitura, com substituição atómica após validação da origem. Usar um diretório por fonte autorizada. Executar uma instância de ingestão. Restringir permissões de escrita a administradores. Nunca aceitar URLs ou uploads do cliente. Manter segredos fora do repositório, isolar Redis e PostgreSQL, aplicar TLS e limites de pedidos no gateway. Manter a localização GPS apenas no dispositivo. Antes do lançamento validar licença comercial, atribuição, retenção de identificadores, impacto RGPD, restauro de backups, alertas de atraso e capacidade com cada operador.

## Evolução para viagens diretas
O módulo de viagens publica um índice imutável por fonte, reconstruído do ZIP em cada arranque. Os dados operacionais mantêm-se no PostGIS. Uma falha ao importar horários não deve interromper o seguimento. A API associa as viagens a um calendário local e cruza as passagens com TripUpdates. O cliente calcula a proximidade no dispositivo e guarda identificadores favoritos localmente. O aviso de saída usa a hora de chegada escolhida e dispensa rastreio em segundo plano.

O módulo de viagens resolve a próxima passagem a partir da sequência e data GTFS. A interface distingue horário programado e previsão, calcula a distância geodésica localmente e interpola apenas observações do mesmo veículo e viagem. O movimento artificial contínuo pertence exclusivamente à prévia.
