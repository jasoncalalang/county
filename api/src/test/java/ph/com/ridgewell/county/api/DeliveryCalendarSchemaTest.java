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
import org.junit.jupiter.api.function.Executable;

/**
 * The delivery calendar in the schema (plan PI7, M1): days without delivery and cut-offs by weekday,
 * one of each per branch, and a reseller's delivery days, which are never null.
 */
@QuarkusTest
class DeliveryCalendarSchemaTest {
  @Inject AgroalDataSource source;

  private static final String CHECK_VIOLATION = "23514";
  private static final String UNIQUE_VIOLATION = "23505";
  private static final String TOO_LONG = "22001";

  private long business(Connection c) throws SQLException {
    TestSql.requireTable(c, "delivery_blackout");
    TestSql.requireTable(c, "cutoff_override");
    return TestOwners.createBusiness(c, "calendar-schema-" + UUID.randomUUID());
  }

  private static int blackout(Connection c, long tenant, String date, String label)
      throws SQLException {
    return TestSql.execute(
        c,
        "INSERT INTO delivery_blackout(tenant_id,branch_id,blackout_date,label) VALUES (?,"
            + TestSql.firstBranch(tenant)
            + ",?::date,?)",
        tenant,
        date,
        label);
  }

  private static int cutoff(Connection c, long tenant, int day, String time) throws SQLException {
    return TestSql.execute(
        c,
        "INSERT INTO cutoff_override(tenant_id,branch_id,day_of_week,cutoff) VALUES (?,"
            + TestSql.firstBranch(tenant)
            + ",?,?::time)",
        tenant,
        day,
        time);
  }

  private static void refused(String state, Executable call, String shown) {
    var error = assertThrows(SQLException.class, call, shown);
    assertEquals(state, error.getSQLState(), shown + ": " + error.getMessage());
  }

  @Test
  void aBusinessClosesADateOnceWithANoteOfAtMostEightyCharacters() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      assertEquals(1, blackout(c, tenant, "2026-12-25", "Christmas Day"));
      refused(UNIQUE_VIOLATION, () -> blackout(c, tenant, "2026-12-25", "Again"), "same date");
      refused(TOO_LONG, () -> blackout(c, tenant, "2026-12-26", "x".repeat(81)), "81 characters");
      assertEquals(1, blackout(c, tenant, "2026-12-26", "x".repeat(80)));
      assertEquals(
          1,
          TestSql.execute(
              c,
              "INSERT INTO delivery_blackout(tenant_id,branch_id,blackout_date) VALUES (?,"
                  + TestSql.firstBranch(tenant)
                  + ",'2026-12-27')",
              tenant));
      assertEquals(
          "",
          TestSql.one(
                  c,
                  "SELECT label FROM delivery_blackout WHERE tenant_id=? AND"
                      + " blackout_date='2026-12-27'",
                  tenant)
              .get("label"));
      long other = business(c);
      assertEquals(1, blackout(c, other, "2026-12-25", "Christmas Day"));
    }
  }

  @Test
  void aBusinessGivesAWeekdayFromOneToSevenOneCutoff() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      assertEquals(1, cutoff(c, tenant, 5, "12:00"));
      refused(UNIQUE_VIOLATION, () -> cutoff(c, tenant, 5, "13:00"), "same weekday");
      refused(CHECK_VIOLATION, () -> cutoff(c, tenant, 0, "12:00"), "weekday 0");
      refused(CHECK_VIOLATION, () -> cutoff(c, tenant, 8, "12:00"), "weekday 8");
      assertEquals(1, cutoff(c, tenant, 7, "09:00"));
      assertEquals(1, cutoff(c, tenant, 1, "00:00"));
      long other = business(c);
      assertEquals(1, cutoff(c, other, 5, "15:00"));
    }
  }

  // Plan PI15, B-M5
  @Test
  void twoBranchesOfABusinessCloseTheSameDateAndGiveTheSameWeekdayACutoff() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      assertEquals(1, blackout(c, tenant, "2026-12-25", "Christmas Day"));
      assertEquals(1, cutoff(c, tenant, 5, "12:00"));
      long cebu = BranchFixtures.cebu(c, tenant);
      assertDoesNotThrow(() -> BranchFixtures.closeDay(c, cebu, "2026-12-25"));
      assertDoesNotThrow(() -> BranchFixtures.cutoff(c, cebu, 5, "11:00"));
      assertEquals(List.of("2026-12-25", "5=11:00:00"), BranchFixtures.rowsOf(c, cebu));
      refused(
          UNIQUE_VIOLATION, () -> BranchFixtures.closeDay(c, cebu, "2026-12-25"), "the same date");
      refused(UNIQUE_VIOLATION, () -> BranchFixtures.cutoff(c, cebu, 5, "10:00"), "weekday 5");
    }
  }

  @Test
  void aResellersDeliveryDaysAreNeverNullDefaultToNoneAndHoldOnlyOneToSeven() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long reseller =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
                      + TestSql.firstBranch(tenant)
                      + ",'Rosa','+639171234567',?) RETURNING id",
                  tenant,
                  DiscrepancyFixtures.token()));
      var row = TestSql.one(c, "SELECT delivery_days AS days FROM reseller WHERE id=?", reseller);
      assertArrayEquals(new Integer[] {}, (Integer[]) ((Array) row.get("days")).getArray());
      var column =
          TestSql.one(
              c,
              "SELECT data_type, is_nullable FROM information_schema.columns WHERE table_schema ="
                  + " current_schema() AND table_name = 'reseller' AND column_name ="
                  + " 'delivery_days'");
      assertEquals(List.of("ARRAY", "NO"), List.of(column.get("data_type"), column.get("is_nullable")));
      String save = "UPDATE reseller SET delivery_days = ?::int[] WHERE id = ?";
      for (String days : new String[] {"{0}", "{8}", "{2,8}"})
        refused(CHECK_VIOLATION, () -> TestSql.execute(c, save, days, reseller), days);
      refused(
          "23502",
          () -> TestSql.execute(c, "UPDATE reseller SET delivery_days = NULL WHERE id = ?", reseller),
          "null");
      assertEquals(1, TestSql.execute(c, save, "{2,5}", reseller));
      assertEquals(1, TestSql.execute(c, save, "{1,2,3,4,5,6,7}", reseller));
      assertEquals(1, TestSql.execute(c, save, "{}", reseller));
    }
  }
}
