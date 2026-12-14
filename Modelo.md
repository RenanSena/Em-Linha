# Modelo relacional
Cada identificador GTFS é texto opaco. A chave da fonte evita colisões entre operadores.

| Relação | Chave primária | Atributos e referências |
|---|---|---|
| line | source, id | name para apresentação |
| trip | source, id | line_id obrigatório, FK composta para line |
| vehicle | source, id | line_id obrigatório, FK composta para line, posição Point 4326 e observed_at timestamptz |
| feed | source | impressão digital do ZIP e instante do último snapshot |

Uma linha tem zero ou mais viagens e veículos. Um veículo representa a observação atual, sem histórico. Longitude precede latitude. O índice GiST suporta pesquisa espacial e o índice por linha e instante serve a consulta móvel. Alterar o catálogo invalida viagens e veículos por cascata dentro da mesma transação. Guardar instantes UTC e converter no cliente, incluindo nos Açores. Flyway versiona o esquema. Fazer backup antes de migrações destrutivas e corrigir por migração posterior.

## Índices de leitura de viagens
Para cada fonte, stop_id identifica a paragem. trip_id referencia uma linha com route_type e um service_id. Cada passagem liga viagem e paragem com ordem e segundos desde o início do dia de serviço. calendar_dates tem precedência sobre calendar. TripUpdates são efémeros e indexados por viagem, data e passagem. O índice em memória evita duplicar o ZIP no PostgreSQL e exige dimensionar a memória segundo o número de passagens.

A migração V2 acrescenta a vehicle a viagem, o dia de serviço e a referência à paragem (sequência e identificador). São campos opcionais, sem histórico. Uma posição sem correspondência continua visível.
