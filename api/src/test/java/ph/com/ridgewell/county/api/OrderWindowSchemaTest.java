package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Array;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The order window in the schema: an optional start and end time, closed weekdays as 1 to 7, and
 * defaults that mean always open.
 */
@QuarkusTest
class OrderWindowSchemaTest {
  @Inject AgroalDataSource source;

  private static final String CHECK_VIOLATION = "23514";
  private static final String UPDATE =
      "UPDATE business SET order_window_start = ?::time, order_window_end = ?::time,"
          + " restricted_days = ?::int[] WHERE id = ?";

  private long business(Connection c) throws SQLException {
    return TestOwners.createBusiness(c, "window-schema-" + UUID.randomUUID());
  }

  private static int save(Connection c, long id, String start, String end, String days)
      throws SQLException {
    return TestSql.execute(c, UPDATE, start, end, days, id);
  }

  @Test
  void aBusinessHasNoHoursAndNoClosedDaysUntilTheyAreSet() throws SQLException {
    try (Connection c = source.getConnection()) {
      long id = business(c);
      var window =
          TestSql.one(
              c,
              "SELECT order_window_start AS start, order_window_end AS finish, restricted_days AS days"
                  + " FROM business WHERE id = ?",
              id);
      assertNull(window.get("start"));
      assertNull(window.get("finish"));
      assertArrayEquals(new Integer[] {}, (Integer[]) ((Array) window.get("days")).getArray());
    }
  }

  @Test
  void theColumnsAreTimesAndAnIntegerArrayThatIsNeverNull() throws SQLException {
    try (Connection c = source.getConnection()) {
      var columns =
          TestSql.rows(
              c,
              "SELECT column_name, data_type, is_nullable FROM information_schema.columns"
                  + " WHERE table_schema = current_schema() AND table_name = 'business'"
                  + " AND column_name IN ('order_window_start','order_window_end','restricted_days')"
                  + " ORDER BY column_name");
      assertEquals(
          List.of(
              List.of("order_window_end", "time without time zone", "YES"),
              List.of("order_window_start", "time without time zone", "YES"),
              List.of("restricted_days", "ARRAY", "NO")),
          columns.stream()
              .map(r -> List.of(r.get("column_name"), r.get("data_type"), r.get("is_nullable")))
              .toList());
    }
  }

  @Test
  void theDatabaseRefusesOneTimeAloneAndAnEmptyOrBackwardsWindow() throws SQLException {
    try (Connection c = source.getConnection()) {
      long id = business(c);
      for (String[] refused :
          new String[][] {
            {"08:00", null},
            {null, "17:00"},
            {"08:00", "08:00"},
            {"17:00", "08:00"}
          }) {
        String shown = refused[0] + " to " + refused[1];
        var error =
            assertThrows(SQLException.class, () -> save(c, id, refused[0], refused[1], "{}"), shown);
        assertEquals(CHECK_VIOLATION, error.getSQLState(), shown + ": " + error.getMessage());
      }
      assertEquals(1, save(c, id, "08:00", "17:00", "{}"));
      assertEquals(1, save(c, id, "00:00", "23:59:59", "{}"));
      assertEquals(1, save(c, id, null, null, "{}"));
    }
  }

  @Test
  void theDatabaseRefusesADayOutsideOneToSevenAndAllSevenDays() throws SQLException {
    try (Connection c = source.getConnection()) {
      long id = business(c);
      for (String days : new String[] {"{0}", "{8}", "{1,8}", "{-1}", "{1,2,3,4,5,6,7}"}) {
        var error = assertThrows(SQLException.class, () -> save(c, id, null, null, days), days);
        assertEquals(CHECK_VIOLATION, error.getSQLState(), days + ": " + error.getMessage());
      }
      assertEquals(1, save(c, id, null, null, "{1,2,3,4,5,6}"));
      assertEquals(1, save(c, id, null, null, "{7}"));
      assertEquals(1, save(c, id, null, null, "{}"));
    }
  }
}
