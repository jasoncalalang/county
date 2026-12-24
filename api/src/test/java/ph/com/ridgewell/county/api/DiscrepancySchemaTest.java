package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.*;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * C10: a report changes only by being resolved, once, and nothing removes it or its lines. The
 * database refuses, whatever the application does.
 */
@QuarkusTest
class DiscrepancySchemaTest {
  @Inject AgroalDataSource source;

  record Fixture(Shop shop, Order order, long report) {}

  private Fixture fixture(Connection c, String filedBy) throws SQLException {
    Shop s = DiscrepancyFixtures.shop(c, "disc-schema-" + UUID.randomUUID());
    Order o = delivered(c, s, s.rosa(), ham(s, "10"));
    return new Fixture(s, o, report(c, s, o, filedBy));
  }

  private static Object value(Connection c, String sql, long id) throws SQLException {
    return TestSql.one(c, sql, id).get("v");
  }

  @Test
  void aLineCannotBeUpdatedOrDeleted() throws SQLException {
    try (Connection c = source.getConnection()) {
      var f = fixture(c, "reseller");
      long line =
          TestSql.id(TestSql.one(c, "SELECT id FROM discrepancy_line WHERE report_id=?", f.report()));

      assertThrows(
          SQLException.class,
          () -> TestSql.execute(c, "UPDATE discrepancy_line SET received_quantity=9 WHERE id=?", line));
      assertThrows(
          SQLException.class,
          () -> TestSql.execute(c, "UPDATE discrepancy_line SET shortfall_total=0 WHERE id=?", line));
      assertThrows(
          SQLException.class,
          () -> TestSql.execute(c, "DELETE FROM discrepancy_line WHERE id=?", line));

      assertEquals(
          0,
          ((java.math.BigDecimal)
                  value(c, "SELECT received_quantity - 8 AS v FROM discrepancy_line WHERE id=?", line))
              .signum());
    }
  }

  /** Plan PI9, M3: a migration that fills a column of the lines turns their guard back on. */
  @Test
  void theLinesGuardIsOnAfterEveryMigration() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          "O",
          TestSql.one(
                  c,
                  "SELECT tgenabled::text AS v FROM pg_trigger WHERE tgrelid ="
                      + " 'discrepancy_line'::regclass AND tgname = 'discrepancy_line_append_only'")
              .get("v"));
    }
  }

  @Test
  void aReportCannotBeDeletedAndAnUnresolvedOneChangesOnlyByBeingResolved() throws SQLException {
    try (Connection c = source.getConnection()) {
      var f = fixture(c, "reseller");

      assertThrows(
          SQLException.class,
          () -> TestSql.execute(c, "DELETE FROM discrepancy_report WHERE id=?", f.report()));
      // What was captured at filing stays.
      for (String change :
          new String[] {
            "note='Edited'",
            "shortfall_total=0",
            "filed_by='owner'",
            "filed_at=now() + interval '1 day'",
            "order_id=order_id + 1",
            "idempotency_key=gen_random_uuid()",
            // Not a resolution: the status stays open.
            "resolution_note='Pre-written'"
          })
        assertThrows(
            SQLException.class,
            () ->
                TestSql.execute(
                    c, "UPDATE discrepancy_report SET " + change + " WHERE id=?", f.report()),
            change);
      assertEquals("open", value(c, "SELECT status AS v FROM discrepancy_report WHERE id=?", f.report()));
      assertEquals("", value(c, "SELECT note AS v FROM discrepancy_report WHERE id=?", f.report()));
    }
  }

  @Test
  void aReportIsResolvedOnceAndThenNeverChangesAgain() throws SQLException {
    try (Connection c = source.getConnection()) {
      var f = fixture(c, "reseller");

      assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE discrepancy_report SET status='approved', resolved_by='owner',"
                  + " resolved_at=now(), resolution_note='Fine' WHERE id=?",
              f.report()));

      for (String change :
          new String[] {
            "status='declined', resolved_by='owner', resolved_at=now()",
            "resolution_note='Changed my mind'",
            "status='open', resolved_by=NULL, resolved_at=NULL",
            "note='Edited'"
          })
        assertThrows(
            SQLException.class,
            () ->
                TestSql.execute(
                    c, "UPDATE discrepancy_report SET " + change + " WHERE id=?", f.report()),
            change);
      assertThrows(
          SQLException.class,
          () -> TestSql.execute(c, "DELETE FROM discrepancy_report WHERE id=?", f.report()));
      assertEquals(
          "approved", value(c, "SELECT status AS v FROM discrepancy_report WHERE id=?", f.report()));
      assertEquals(
          "Fine", value(c, "SELECT resolution_note AS v FROM discrepancy_report WHERE id=?", f.report()));
    }
  }

  @Test
  void theResolverIsRecordedAndIsNeverTheFiler() throws SQLException {
    try (Connection c = source.getConnection()) {
      var byOwner = fixture(c, "owner");
      var byReseller = fixture(c, "reseller");

      // Resolved by the filer, resolved with no resolver or time, open with a resolver.
      assertThrows(
          SQLException.class,
          () ->
              TestSql.execute(
                  c,
                  "UPDATE discrepancy_report SET status='approved', resolved_by='owner',"
                      + " resolved_at=now() WHERE id=?",
                  byOwner.report()));
      assertThrows(
          SQLException.class,
          () ->
              TestSql.execute(
                  c,
                  "UPDATE discrepancy_report SET status='approved' WHERE id=?",
                  byReseller.report()));
      assertThrows(
          SQLException.class,
          () ->
              TestSql.execute(
                  c,
                  "UPDATE discrepancy_report SET resolved_by='owner', resolved_at=now() WHERE id=?",
                  byReseller.report()));
      assertThrows(
          SQLException.class,
          () ->
              TestSql.execute(
                  c,
                  "UPDATE discrepancy_report SET status='approved', resolved_by='reseller',"
                      + " resolved_at=now() WHERE id=?",
                  byReseller.report()));

      assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE discrepancy_report SET status='declined', resolved_by='reseller',"
                  + " resolved_at=now() WHERE id=?",
              byOwner.report()));
    }
  }

  @Test
  void aSecondReportOnAnOrderAndAKeyUsedTwiceAreRefused() throws SQLException {
    try (Connection c = source.getConnection()) {
      var f = fixture(c, "reseller");
      var key = TestSql.one(c, "SELECT idempotency_key AS v FROM discrepancy_report WHERE id=?", f.report()).get("v");
      Order other = delivered(c, f.shop(), f.shop().rosa(), ham(f.shop(), "10"));

      assertThrows(
          SQLException.class,
          () ->
              TestSql.execute(
                  c,
                  "INSERT INTO discrepancy_report(tenant_id,order_id,filed_by,filed_at,"
                      + "shortfall_total,idempotency_key) VALUES (?,?,'owner',now(),1,?)",
                  f.shop().tenant(),
                  f.order().id(),
                  UUID.randomUUID()));
      assertThrows(
          SQLException.class,
          () ->
              TestSql.execute(
                  c,
                  "INSERT INTO discrepancy_report(tenant_id,order_id,filed_by,filed_at,"
                      + "shortfall_total,idempotency_key) VALUES (?,?,'owner',now(),1,?)",
                  f.shop().tenant(),
                  other.id(),
                  key));
    }
  }

  private static final String CHECK_VIOLATION = "23514";
  private static final String FOREIGN_KEY_VIOLATION = "23503";
  private static final String RAISED = "P0001";

  private static final String INSERT_REPORT =
      "INSERT INTO discrepancy_report(tenant_id,order_id,filed_by,filed_at,shortfall_total,"
          + "idempotency_key,filed_by_user_id) VALUES (?,?,?,now(),1,?,?)";
  private static final String RESOLVE_BY_RESELLER =
      "UPDATE discrepancy_report SET status='approved', resolved_by='reseller',"
          + " resolved_at=now()";

  private static long user(Connection c) throws SQLException {
    return TestSql.id(TestSql.one(c, "INSERT INTO app_user DEFAULT VALUES RETURNING id"));
  }

  /** A report filed by {@code filedBy}, with a user id or null, on a fresh delivered order. */
  private static long file(Connection c, Shop s, String filedBy, Long userId) throws SQLException {
    Order o = delivered(c, s, s.rosa(), ham(s, "10"));
    TestSql.execute(c, INSERT_REPORT, s.tenant(), o.id(), filedBy, UUID.randomUUID(), userId);
    return TestSql.id(TestSql.one(c, "SELECT id FROM discrepancy_report WHERE order_id=?", o.id()));
  }

  private static String stateOf(Connection c, String sql, Object... args) {
    return assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args)).getSQLState();
  }

  private static Object stored(Connection c, String column, long report) throws SQLException {
    return TestSql.one(c, "SELECT " + column + " AS v FROM discrepancy_report WHERE id=?", report)
        .get("v");
  }

  /** The two columns, with their nullability and type: the tests that write them start here. */
  private static void assertUserColumns(Connection c) throws SQLException {
    var columns =
        TestSql.rows(
            c,
            "SELECT column_name, is_nullable, data_type FROM information_schema.columns"
                + " WHERE table_schema = current_schema() AND table_name = 'discrepancy_report'"
                + " AND column_name LIKE '%_user_id' ORDER BY column_name");
    assertEquals(
        java.util.List.of(
            java.util.List.of("filed_by_user_id", "YES", "bigint"),
            java.util.List.of("resolved_by_user_id", "YES", "bigint")),
        columns.stream()
            .map(
                r ->
                    java.util.List.of(
                        r.get("column_name"), r.get("is_nullable"), r.get("data_type")))
            .toList());
  }

  @Test
  void theReportHasTwoNullableUserColumns() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertUserColumns(c);
    }
  }

  @Test
  void aFilingUserIsOnlyAcceptedOnTheOwnersSideAndMustBeAUser() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertUserColumns(c);
      Shop s = DiscrepancyFixtures.shop(c, "disc-schema-" + UUID.randomUUID());
      long user = user(c);

      long owners = file(c, s, "owner", user);
      assertEquals(user, ((Number) stored(c, "filed_by_user_id", owners)).longValue());

      Order other = delivered(c, s, s.rosa(), ham(s, "10"));
      assertEquals(
          CHECK_VIOLATION,
          stateOf(c, INSERT_REPORT, s.tenant(), other.id(), "reseller", UUID.randomUUID(), user));
      assertEquals(
          FOREIGN_KEY_VIOLATION,
          stateOf(
              c, INSERT_REPORT, s.tenant(), other.id(), "owner", UUID.randomUUID(), Long.MAX_VALUE));
      assertEquals(0, DiscrepancyFixtures.reports(c, s.tenant(), other.id()));
    }
  }

  @Test
  void aResolvingUserIsOnlyAcceptedOnTheOwnersSideAndMustBeAUser() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertUserColumns(c);
      Shop s = DiscrepancyFixtures.shop(c, "disc-schema-" + UUID.randomUUID());
      long user = user(c);
      long byReseller = file(c, s, "reseller", null);
      long byOwner = file(c, s, "owner", null);

      assertEquals(
          CHECK_VIOLATION,
          stateOf(c, RESOLVE_BY_RESELLER + ", resolved_by_user_id=? WHERE id=?", user, byOwner));
      assertEquals(
          FOREIGN_KEY_VIOLATION,
          stateOf(
              c,
              "UPDATE discrepancy_report SET status='approved', resolved_by='owner',"
                  + " resolved_at=now(), resolved_by_user_id=? WHERE id=?",
              Long.MAX_VALUE,
              byReseller));
      assertEquals("open", stored(c, "status", byOwner));
      assertEquals("open", stored(c, "status", byReseller));

      assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE discrepancy_report SET status='approved', resolved_by='owner',"
                  + " resolved_at=now(), resolved_by_user_id=? WHERE id=?",
              user,
              byReseller));
      assertEquals(user, ((Number) stored(c, "resolved_by_user_id", byReseller)).longValue());
      assertNull(stored(c, "filed_by_user_id", byReseller));
    }
  }

  @Test
  void resolvingCannotChangeWhoFiled() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertUserColumns(c);
      Shop s = DiscrepancyFixtures.shop(c, "disc-schema-" + UUID.randomUUID());
      long filer = user(c);
      long other = user(c);
      long filed = file(c, s, "owner", filer);
      long unattributed = file(c, s, "owner", null);

      assertEquals(
          RAISED, stateOf(c, RESOLVE_BY_RESELLER + ", filed_by_user_id=? WHERE id=?", other, filed));
      assertEquals(
          RAISED,
          stateOf(c, RESOLVE_BY_RESELLER + ", filed_by_user_id=NULL WHERE id=?", filed));
      assertEquals(
          RAISED,
          stateOf(c, RESOLVE_BY_RESELLER + ", filed_by_user_id=? WHERE id=?", filer, unattributed));
      assertEquals("open", stored(c, "status", filed));
      assertEquals("open", stored(c, "status", unattributed));

      assertEquals(1, TestSql.execute(c, RESOLVE_BY_RESELLER + " WHERE id=?", filed));
      assertEquals(filer, ((Number) stored(c, "filed_by_user_id", filed)).longValue());
      assertNull(stored(c, "resolved_by_user_id", filed));
    }
  }

  @Test
  void aReportWrittenWithoutEitherUserStillInsertsAndResolves() throws SQLException {
    try (Connection c = source.getConnection()) {
      var f = fixture(c, "reseller");

      assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE discrepancy_report SET status='approved', resolved_by='owner',"
                  + " resolved_at=now() WHERE id=?",
              f.report()));
      assertEquals("approved", stored(c, "status", f.report()));
    }
  }
}
