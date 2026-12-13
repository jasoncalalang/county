package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** V12: a staff member is a row naming the business, the user and who invited them. */
@QuarkusTest
class StaffSchemaTest {
  @Inject AgroalDataSource source;

  private static final String UNIQUE_VIOLATION = "23505";
  private static final String FOREIGN_KEY_VIOLATION = "23503";
  private static final String NOT_NULL_VIOLATION = "23502";
  private static final String INSERT =
      "INSERT INTO staff_member(tenant_id, user_id, invited_by_user_id) VALUES (?, ?, ?)";

  private static long user(Connection c) throws SQLException {
    return TestSql.id(TestSql.one(c, "INSERT INTO app_user DEFAULT VALUES RETURNING id"));
  }

  private static long owner(Connection c, long tenant) throws SQLException {
    return ((Number) TestSql.one(c, "SELECT owner_user_id AS id FROM business WHERE id = ?", tenant).get("id"))
        .longValue();
  }

  private static String stateOf(SQLException e) {
    return e.getSQLState();
  }

  @Test
  void theTableHasTheFiveColumnsAndNoneIsNullable() throws SQLException {
    try (Connection c = source.getConnection()) {
      var columns =
          TestSql.rows(
              c,
              "SELECT column_name, is_nullable FROM information_schema.columns"
                  + " WHERE table_schema = current_schema() AND table_name = 'staff_member'"
                  + " ORDER BY column_name");
      assertEquals(
          List.of(
              List.of("id", "NO"),
              List.of("invited_by_user_id", "NO"),
              List.of("joined_at", "NO"),
              List.of("tenant_id", "NO"),
              List.of("user_id", "NO")),
          columns.stream().map(r -> List.of(r.get("column_name"), r.get("is_nullable"))).toList());
    }
  }

  @Test
  void aStaffMemberIsOneRowWithTheTimeTheyJoined() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      long member = user(c);
      assertEquals(1, TestSql.execute(c, INSERT, tenant, member, owner(c, tenant)));
      var row =
          TestSql.one(
              c,
              "SELECT id, joined_at IS NOT NULL AS joined FROM staff_member WHERE user_id = ?",
              member);
      assertEquals(true, row.get("joined"));
    }
  }

  @Test
  void aUserIsStaffOfAtMostOneBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      long first = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      long second = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      long member = user(c);
      assertEquals(1, TestSql.execute(c, INSERT, first, member, owner(c, first)));
      var e =
          assertThrows(
              SQLException.class, () -> TestSql.execute(c, INSERT, second, member, owner(c, second)));
      assertEquals(UNIQUE_VIOLATION, stateOf(e));
      var again =
          assertThrows(
              SQLException.class, () -> TestSql.execute(c, INSERT, first, member, owner(c, first)));
      assertEquals(UNIQUE_VIOLATION, stateOf(again));
    }
  }

  @Test
  void aMemberOfAnUnknownBusinessIsRefused() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      long member = user(c);
      var e =
          assertThrows(
              SQLException.class,
              () -> TestSql.execute(c, INSERT, Long.MAX_VALUE, member, owner(c, tenant)));
      assertEquals(FOREIGN_KEY_VIOLATION, stateOf(e));
    }
  }

  @Test
  void anUnknownUserCannotBeStaffNorInviteSomeone() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      long member = user(c);
      var unknownMember =
          assertThrows(
              SQLException.class,
              () -> TestSql.execute(c, INSERT, tenant, Long.MAX_VALUE, owner(c, tenant)));
      assertEquals(FOREIGN_KEY_VIOLATION, stateOf(unknownMember));
      var unknownInviter =
          assertThrows(
              SQLException.class, () -> TestSql.execute(c, INSERT, tenant, member, Long.MAX_VALUE));
      assertEquals(FOREIGN_KEY_VIOLATION, stateOf(unknownInviter));
    }
  }

  @Test
  void aRowWithNoInviterIsRefused() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      long member = user(c);
      var e =
          assertThrows(
              SQLException.class,
              () ->
                  TestSql.execute(
                      c,
                      "INSERT INTO staff_member(tenant_id, user_id) VALUES (?, ?)",
                      tenant,
                      member));
      assertEquals(NOT_NULL_VIOLATION, stateOf(e));
    }
  }

  @Test
  void theRecordOfWhoActedHoldsIdsAndNoEmailOrName() throws SQLException {
    try (Connection c = source.getConnection()) {
      var holding =
          TestSql.rows(
              c,
              "SELECT table_name, column_name FROM information_schema.columns"
                  + " WHERE table_schema = current_schema()"
                  + " AND table_name IN ('order_event', 'discrepancy_report', 'staff_member')"
                  + " AND column_name ~ '(email|name|mobile|phone|address)'"
                  + " ORDER BY table_name, column_name");
      assertEquals(List.of(), holding);
      var checked =
          TestSql.rows(
              c,
              "SELECT count(DISTINCT table_name) AS n FROM information_schema.columns"
                  + " WHERE table_schema = current_schema()"
                  + " AND table_name IN ('order_event', 'discrepancy_report', 'staff_member')");
      assertEquals(3L, ((Number) checked.getFirst().get("n")).longValue());
    }
  }

  private static final String CHECK_VIOLATION = "23514";
  private static final String INSERT_INVITATION =
      "INSERT INTO staff_invitation(tenant_id, email, invited_by_user_id, invited_at, expires_at)"
          + " VALUES (?, ?, ?, now(), now() + interval '7 days')";

  @Test
  void anInvitationIsARowWithTheAddressWhoInvitedAndWhenItExpires() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "staff_invitation");
      var columns =
          TestSql.rows(
              c,
              "SELECT column_name, is_nullable FROM information_schema.columns"
                  + " WHERE table_schema = current_schema() AND table_name = 'staff_invitation'"
                  + " ORDER BY column_name");
      assertEquals(
          List.of(
              List.of("email", "NO"),
              List.of("expires_at", "NO"),
              List.of("id", "NO"),
              List.of("invited_at", "NO"),
              List.of("invited_by_user_id", "NO"),
              List.of("tenant_id", "NO")),
          columns.stream().map(r -> List.of(r.get("column_name"), r.get("is_nullable"))).toList());
      long tenant = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      assertEquals(1, TestSql.execute(c, INSERT_INVITATION, tenant, "fixture.one@gmail.com", owner(c, tenant)));
      assertEquals(
          1L,
          ((Number)
                  TestSql.one(
                          c,
                          "SELECT count(*) AS n FROM pg_indexes WHERE schemaname = current_schema()"
                              + " AND tablename = 'staff_invitation' AND indexdef LIKE '%(email)%'")
                      .get("n"))
              .longValue());
    }
  }

  @Test
  void anAddressIsInvitedOnceInABusinessAndOnlyInLowerCase() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "staff_invitation");
      long tenant = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      long owner = owner(c, tenant);
      assertEquals(1, TestSql.execute(c, INSERT_INVITATION, tenant, "fixture.one@gmail.com", owner));

      assertEquals(
          UNIQUE_VIOLATION,
          stateOf(
              assertThrows(
                  SQLException.class,
                  () -> TestSql.execute(c, INSERT_INVITATION, tenant, "fixture.one@gmail.com", owner))));
      assertEquals(
          CHECK_VIOLATION,
          stateOf(
              assertThrows(
                  SQLException.class,
                  () -> TestSql.execute(c, INSERT_INVITATION, tenant, "Fixture.Two@gmail.com", owner))));
      assertEquals(
          FOREIGN_KEY_VIOLATION,
          stateOf(
              assertThrows(
                  SQLException.class,
                  () -> TestSql.execute(c, INSERT_INVITATION, Long.MAX_VALUE, "fixture.three@gmail.com", owner))));
      assertEquals(
          FOREIGN_KEY_VIOLATION,
          stateOf(
              assertThrows(
                  SQLException.class,
                  () -> TestSql.execute(c, INSERT_INVITATION, tenant, "fixture.four@gmail.com", Long.MAX_VALUE))));
    }
  }

  @Test
  void twoBusinessesMayInviteTheSameAddress() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "staff_invitation");
      long first = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      long second = TestOwners.createBusiness(c, "staff-schema-" + UUID.randomUUID());
      assertEquals(1, TestSql.execute(c, INSERT_INVITATION, first, "fixture.shared@gmail.com", owner(c, first)));
      assertEquals(1, TestSql.execute(c, INSERT_INVITATION, second, "fixture.shared@gmail.com", owner(c, second)));
    }
  }
}
