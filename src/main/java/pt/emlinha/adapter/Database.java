package pt.emlinha.adapter;

import java.sql.Timestamp;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pt.emlinha.catalog.Catalog;
import pt.emlinha.tracking.*;

@Repository
public class Database implements Transit {
  private final JdbcTemplate db;

  public Database(JdbcTemplate db) {
    this.db = db;
  }

  public boolean known(String source, String digest) {
    return db.queryForObject(
        "select exists(select from feed where source=? and digest=?)",
        Boolean.class,
        source,
        digest);
  }

  @Transactional
  public void replace(String source, String digest, Catalog catalog) {
    db.update(
        """
        insert into feed(source,digest) values (?,?) on conflict(source)
        do update set digest=excluded.digest, refreshed=null
        """,
        source,
        digest);
    db.update("delete from line where source=?", source);
    insert("insert into line values(?,?,?)", source, catalog.lines());
    insert("insert into trip values(?,?,?)", source, catalog.trips());
  }

  private void insert(String sql, String source, Map<String, String> rows) {
    db.batchUpdate(
        sql,
        rows.entrySet(),
        1000,
        (statement, row) -> {
          statement.setString(1, source);
          statement.setString(2, row.getKey());
          statement.setString(3, row.getValue());
        });
  }

  @Transactional
  public void update(String source, Snapshot snapshot) {
    var time = Timestamp.from(snapshot.time());
    if (db.update(
            "update feed set refreshed=? where source=? and (refreshed is null or refreshed<?)",
            time,
            source,
            time)
        == 0) return;
    var trips = new HashMap<String, String>();
    var missing =
        snapshot.positions().stream()
            .filter(p -> p.route().isBlank())
            .map(Snapshot.Position::trip)
            .distinct()
            .toArray(String[]::new);
    if (missing.length > 0)
      db.query(
          "select id,line_id from trip where source=? and id=any(?)",
          rs -> {
            trips.put(rs.getString(1), rs.getString(2));
          },
          source,
          missing);
    db.update("delete from vehicle where source=?", source);
    db.batchUpdate(
        """
        insert into vehicle select source,?,id,ST_SetSRID(ST_Point(?,?),4326),?,?,?,?,?
        from line where source=? and id=?
        """,
        snapshot.positions(),
        500,
        (s, p) -> {
          s.setString(1, p.id());
          s.setDouble(2, p.lon());
          s.setDouble(3, p.lat());
          s.setTimestamp(4, Timestamp.from(p.observed()));
          s.setString(5, p.trip());
          s.setString(6, p.date());
          s.setObject(7, p.sequence());
          s.setString(8, p.stop());
          s.setString(9, source);
          s.setString(10, snapshot.resolve(p, trips));
        });
  }

  public List<Line> lines() {
    return db.query(
        "select source,id,name from line order by name,source,id",
        (r, i) -> new Line(r.getString(1), r.getString(2), r.getString(3)));
  }

  public List<Vehicle> vehicles(String source, String line) {
    return db.query(
        """
select id,ST_Y(position),ST_X(position),observed_at,trip_id,service_day,next_sequence,next_stop from vehicle
where source=? and line_id=? and observed_at > now()-interval '120 seconds'
order by observed_at desc,id limit 500
""",
        (r, i) ->
            new Vehicle(
                r.getString(1),
                r.getDouble(2),
                r.getDouble(3),
                r.getTimestamp(4).toInstant(),
                r.getString(5),
                r.getString(6),
                r.getObject(7, Integer.class),
                r.getString(8)),
        source,
        line);
  }
}
