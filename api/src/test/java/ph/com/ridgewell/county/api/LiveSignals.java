package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.postgresql.PGConnection;

/** Listens as a pod does, on a connection of its own, to what the database tells of each write. */
final class LiveSignals implements AutoCloseable {
  private static final long SECONDS = 10;

  private final DataSource source;
  private final Connection listening;
  private final String schema;

  LiveSignals(DataSource source) throws SQLException {
    this.source = source;
    listening = source.getConnection();
    schema = (String) TestSql.one(listening, "SELECT current_schema() AS s").get("s");
    TestSql.execute(listening, "LISTEN county_changed");
  }

  /** What tells of a write to this business. */
  String of(long tenant) {
    return schema + ":" + tenant;
  }

  /** What is told while this runs, and all of it: PostgreSQL tells in the order of the commits. */
  List<String> of(Runnable acts) throws SQLException {
    acts.run();
    String last = "last:" + UUID.randomUUID();
    try (Connection c = source.getConnection()) {
      TestSql.rows(c, "SELECT pg_notify('county_changed', ?)", last);
    }
    List<String> told = new ArrayList<>();
    long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(SECONDS);
    while (!told.contains(last)) {
      assertTrue(System.nanoTime() < giveUp, "nothing was told in " + SECONDS + " seconds");
      for (var each : listening.unwrap(PGConnection.class).getNotifications(1000))
        told.add(each.getParameter());
    }
    return told.subList(0, told.indexOf(last));
  }

  @Override
  public void close() throws SQLException {
    try (listening) {
      TestSql.execute(listening, "UNLISTEN *");
    }
  }
}
