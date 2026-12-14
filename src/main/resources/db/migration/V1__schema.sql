create extension if not exists postgis;
create table feed(source text primary key, digest text not null, refreshed timestamptz);
create table line(source text references feed, id text, name text not null, primary key(source,id));
create table trip(source text,id text,line_id text not null,primary key(source,id),
 foreign key(source,line_id) references line on delete cascade);
create index trip_route on trip(source,line_id);
create table vehicle(source text,id text,line_id text not null,position geometry(Point,4326) not null,
 observed_at timestamptz not null,primary key(source,id),
 foreign key(source,line_id) references line on delete cascade);
create index vehicle_route on vehicle(source,line_id,observed_at);
create index vehicle_position on vehicle using gist(position);
