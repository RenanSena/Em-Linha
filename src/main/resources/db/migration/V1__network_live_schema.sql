create extension if not exists postgis;

-- Operators and position sources

create table operator (
    id   bigserial primary key,
    slug text unique not null,
    name text not null,
    kind text not null check (kind in ('PUBLIC', 'PRIVATE'))
);

create table source (
    id           bigserial primary key,
    operator_id  bigint references operator (id),
    slug         text unique not null,
    type         text not null check (type in ('GTFS_STATIC', 'GTFS_RT', 'FLEET_GPS', 'DRIVER_APP', 'PASSENGER')),
    trust        numeric(3, 2) not null,
    config       jsonb not null default '{}',
    api_key_hash text,
    enabled      boolean not null default true
);

-- GTFS network, versioned per feed import

create table feed_version (
    id          bigserial primary key,
    operator_id bigint references operator (id),
    source_id   bigint references source (id),
    digest      text not null,
    imported_at timestamptz not null default now(),
    active      boolean not null default false
);

create unique index feed_version_one_active_per_operator on feed_version (operator_id) where active;

create table route (
    feed_version_id bigint not null references feed_version (id) on delete cascade,
    gtfs_id         text not null,
    short_name      text,
    long_name       text,
    route_type      int,
    color           text,
    text_color      text,
    primary key (feed_version_id, gtfs_id)
);

create table stop (
    feed_version_id bigint not null references feed_version (id) on delete cascade,
    gtfs_id         text not null,
    name            text,
    location        geography(Point, 4326),
    parent_station  text,
    primary key (feed_version_id, gtfs_id)
);

create index stop_location_gist on stop using gist (location);

create table shape (
    feed_version_id bigint not null references feed_version (id) on delete cascade,
    gtfs_id         text not null,
    path            geography(LineString, 4326),
    length_m        double precision,
    primary key (feed_version_id, gtfs_id)
);

create table trip (
    feed_version_id bigint not null references feed_version (id) on delete cascade,
    gtfs_id         text not null,
    route_gtfs_id   text,
    service_id      text,
    shape_gtfs_id   text,
    headsign        text,
    direction_id    int,
    primary key (feed_version_id, gtfs_id)
);

create table stop_time (
    feed_version_id bigint not null references feed_version (id) on delete cascade,
    trip_gtfs_id    text not null,
    stop_sequence   int not null,
    stop_gtfs_id    text,
    arrival_s       int,
    departure_s     int,
    shape_dist_m    double precision,
    pickup          boolean,
    drop_off        boolean,
    primary key (feed_version_id, trip_gtfs_id, stop_sequence)
);

create table calendar (
    feed_version_id bigint not null references feed_version (id) on delete cascade,
    service_id      text not null,
    monday          boolean,
    tuesday         boolean,
    wednesday       boolean,
    thursday        boolean,
    friday          boolean,
    saturday        boolean,
    sunday          boolean,
    start_date      date,
    end_date        date,
    primary key (feed_version_id, service_id)
);

create table calendar_date (
    feed_version_id bigint not null references feed_version (id) on delete cascade,
    service_id      text not null,
    date            date not null,
    added           boolean,
    primary key (feed_version_id, service_id, date)
);

-- Vehicles

create table vehicle (
    id          bigserial primary key,
    operator_id bigint references operator (id),
    label       text
);

create table vehicle_source_ref (
    vehicle_id   bigint not null references vehicle (id),
    source_id    bigint not null references source (id),
    external_ref text not null,
    primary key (source_id, external_ref)
);

-- Live history. position_log is partitioned by day; partitions are managed outside this migration.
-- No primary key: any unique constraint on a partitioned table must include the partition key.

create table position_log (
    vehicle_id   bigint,
    observed_at  timestamptz not null,
    location     geography(Point, 4326) not null,
    source_id    bigint,
    trip_gtfs_id text,
    service_date date,
    along_m      double precision,
    confidence   numeric(3, 2)
) partition by range (observed_at);

create index position_log_vehicle_observed_at on position_log (vehicle_id, observed_at);

create table stop_passage (
    id            bigserial primary key,
    vehicle_id    bigint,
    operator_id   bigint,
    route_gtfs_id text,
    trip_gtfs_id  text,
    service_date  date,
    stop_gtfs_id  text,
    stop_sequence int,
    passed_at     timestamptz,
    delay_s       int,
    source_id     bigint
);

create index stop_passage_operator_stop_passed_at on stop_passage (operator_id, stop_gtfs_id, passed_at desc);

-- Spring Modulith event publication registry.
-- Copied from spring-modulith-events-jdbc-2.2.0.jar:
-- org/springframework/modulith/events/jdbc/schemas/v2/schema-postgresql.sql

CREATE TABLE IF NOT EXISTS event_publication
(
  id                     UUID NOT NULL,
  listener_id            TEXT NOT NULL,
  event_type             TEXT NOT NULL,
  serialized_event       TEXT NOT NULL,
  publication_date       TIMESTAMP WITH TIME ZONE NOT NULL,
  completion_date        TIMESTAMP WITH TIME ZONE,
  status                 TEXT,
  completion_attempts    INT,
  last_resubmission_date TIMESTAMP WITH TIME ZONE,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS event_publication_serialized_event_hash_idx ON event_publication USING hash(serialized_event);
CREATE INDEX IF NOT EXISTS event_publication_by_completion_date_idx ON event_publication (completion_date);
