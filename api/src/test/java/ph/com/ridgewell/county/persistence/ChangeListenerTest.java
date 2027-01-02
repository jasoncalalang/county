package ph.com.ridgewell.county.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import ph.com.ridgewell.county.api.TestSql;

/** What a pod takes from the database's channel (plan PI20, T14), and what it makes of a gap in it. */
@QuarkusTest
class ChangeListenerTest {
  private static final String ALL = "all";

  @Inject AgroalDataSource source;
  private final List<Object> told = new ArrayList<>();

  /** The connection it has of the pool, and whether the database answers on it. */
  private Connection taken;

  private boolean answers = true;
  private final ChangeListener listener = new ChangeListener();

  @BeforeEach
  void listen() throws SQLException {
    listener.source = watched();
    listener.streams =
        new LiveStreams() {
          @Override
          public void changed(long tenantId) {
            told.add(tenantId);
          }

          @Override
          public void changedAll() {
            told.add(ALL);
          }
        };
    listener.open();
    told.clear();
  }

  @AfterEach
  void close() {
    listener.close();
  }

  /** The pool, which keeps the last connection it gave and can have it answer nothing. */
  private DataSource watched() {
    return stand(
        DataSource.class,
        source,
        (method, result) -> {
          if (!method.equals("getConnection")) return result;
          taken = (Connection) result;
          return stand(
              Connection.class,
              taken,
              (asked, answer) -> asked.equals("isValid") ? (Object) answers : answer);
        });
  }

  /** What stands for this, and gives back what the test makes of each answer. */
  private static <T> T stand(
      Class<T> type, Object real, BiFunction<String, Object, Object> answer) {
    return type.cast(
        Proxy.newProxyInstance(
            ChangeListenerTest.class.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) -> {
              try {
                return answer.apply(method.getName(), method.invoke(real, args));
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            }));
  }

  private String schema() throws SQLException {
    try (Connection c = source.getConnection()) {
      return (String) TestSql.one(c, "SELECT current_schema() AS s").get("s");
    }
  }

  private void send(String... payloads) throws SQLException {
    try (Connection c = source.getConnection()) {
      for (String payload : payloads)
        TestSql.rows(c, "SELECT pg_notify('county_changed', ?)", payload);
    }
  }

  /** Listens until this business was told of; PostgreSQL tells in the order of the commits. */
  private void hearUntil(long tenant) throws SQLException {
    long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (!told.contains(tenant)) {
      assertTrue(System.nanoTime() < giveUp, "business " + tenant + " was not told of: " + told);
      listener.hear(Duration.ofSeconds(1));
    }
  }

  @Test
  void itTakesOnlyItsOwnSchemasBusinesses() throws SQLException {
    String schema = schema();
    send(
        "x",
        "",
        "other:1",
        ":1",
        schema,
        schema + ":",
        schema + ":1x",
        schema + ": 1",
        schema + ":-1",
        schema + ":1:2",
        schema + ":99999999999999999999",
        schema.toUpperCase() + ":1",
        schema + ":12");

    hearUntil(12);

    assertEquals(List.of(12L), told);
  }

  @Test
  void itAnswersHowManyBusinessesItHeardOf() throws SQLException {
    String schema = schema();
    try (Connection c = source.getConnection()) {
      TestSql.rows(
          c,
          "SELECT pg_notify('county_changed', ? || ':7'), pg_notify('county_changed', ? || ':8')",
          schema,
          schema);
    }

    assertEquals(2, listener.hear(Duration.ofSeconds(10)));

    assertEquals(List.of(7L, 8L), told);
    assertEquals(0, listener.hear(Duration.ofMillis(1)));
  }

  @Test
  void afterItsConnectionWasLostEveryStreamGetsAFrame() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.rows(
          c, "SELECT pg_terminate_backend(?)", taken.unwrap(PGConnection.class).getBackendPID());
    }
    assertThrows(SQLException.class, () -> listener.hear(Duration.ofSeconds(10)));
    assertEquals(List.of(), told);

    listener.open();

    assertEquals(List.of(ALL), told);
    send(schema() + ":5");
    hearUntil(5);
  }

  // A machine that went away says nothing, not even that it did.
  @Test
  void aQuietConnectionThatAnswersNothingIsLostToo() throws SQLException {
    assertEquals(0, listener.hear(Duration.ofMillis(1)));

    answers = false;

    assertThrows(SQLException.class, () -> listener.hear(Duration.ofMillis(1)));
  }

  @Test
  void whatItGivesBackToThePoolListensNoMore() throws SQLException {
    var pooled = (Connection) taken.unwrap(PGConnection.class);
    String channels = "SELECT pg_listening_channels() AS channel";
    assertEquals(
        List.of(Map.of("channel", "county_changed")), TestSql.rows(pooled, channels));

    listener.close();

    assertEquals(List.of(), TestSql.rows(pooled, channels));
  }
}
