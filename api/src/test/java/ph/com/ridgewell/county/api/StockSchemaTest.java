package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Stock on hand as stored (plan PI11, M1 to M3): what the database holds and refuses. */
@QuarkusTest
class StockSchemaTest {
  @Inject AgroalDataSource source;

  @BeforeEach
  void theSchemaHasStock() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "stock_level");
      TestSql.requireTable(c, "stock_movement");
    }
  }

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static DiscrepancyFixtures.Shop shop(Connection c) throws SQLException {
    return DiscrepancyFixtures.shop(c, "stock-schema-" + UUID.randomUUID());
  }

  // M1
  @Test
  void aProductIsNotTrackedAndEachOfItsVariantsHasALevelAtNothing() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long small = CatalogFixtures.firstVariant(c, s.ham());
      long large = CatalogFixtures.variant(c, s.ham(), "500 g", "220");
      assertEquals(
          false,
          TestSql.one(c, "SELECT stock_tracked AS t FROM product WHERE id = ?", s.ham()).get("t"));
      for (long variant : new long[] {small, large}) {
        var level =
            TestSql.one(c, "SELECT * FROM stock_level WHERE variant_id = ?", variant);
        assertEquals(s.tenant(), level.get("tenant_id"));
        assertEquals(new BigDecimal("0.000"), level.get("on_hand"));
        assertEquals(null, level.get("reorder_point"));
      }
    }
  }

  // M1
  @Test
  void aVariantHasOneLevelAtABranchOfItsOwnBusinessAndAReorderPointIsNotNegative() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long variant = CatalogFixtures.firstVariant(c, s.ham());
      String insert =
          "INSERT INTO stock_level(tenant_id,branch_id,variant_id) SELECT id, "
              + TestSql.firstBranch("business.id")
              + ", ? FROM business WHERE id = ?";
      refused(c, "stock_level_one_per_variant_and_branch", insert, variant, s.tenant());
      String reorder = "UPDATE stock_level SET reorder_point = ?::numeric WHERE variant_id = ?";
      refused(c, "stock_level_reorder_point_check", reorder, "-0.001", variant);
      assertEquals(1, TestSql.execute(c, reorder, "0", variant));
      TestSql.execute(c, "DELETE FROM stock_level WHERE variant_id = ?", variant);
      refused(c, "foreign key", insert, variant, shop(c).tenant());
      assertEquals(1, TestSql.execute(c, insert, variant, s.tenant()));
    }
  }

  private static final String MOVE =
      "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,change,on_hand_after,reason,"
          + "order_id,actor_user_id,at,idempotency_key) SELECT id, "
          + TestSql.firstBranch("business.id")
          + ", ?, ?::numeric, ?::numeric, ?, ?, owner_user_id, now(), ? FROM business WHERE id = ?";

  // M1: 9 999 of a selling unit of 1000 and 9 999 of the base unit, delivered at once.
  @Test
  void onHandAndAChangeHoldMoreThanAnyOrderCanTake() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long variant = CatalogFixtures.firstVariant(c, s.ham());
      for (String figure : List.of("10008999", "-10008999")) {
        TestSql.execute(
            c, "UPDATE stock_level SET on_hand = ?::numeric WHERE variant_id = ?", figure, variant);
        assertEquals(
            new BigDecimal(figure + ".000"),
            TestSql.one(c, "SELECT on_hand FROM stock_level WHERE variant_id = ?", variant)
                .get("on_hand"));
        assertEquals(
            1, TestSql.execute(c, MOVE, variant, figure, figure, "count", null, null, s.tenant()));
      }
    }
  }

  // M2
  @Test
  void aMovementIsNeverChangedOrRemoved() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long variant = CatalogFixtures.firstVariant(c, s.ham());
      TestSql.execute(c, MOVE, variant, "5", "5", "received", null, null, s.tenant());
      String append = "stock_movement is append-only";
      refused(c, append, "UPDATE stock_movement SET note = 'x' WHERE variant_id = ?", variant);
      refused(c, append, "DELETE FROM stock_movement WHERE variant_id = ?", variant);
      refused(c, append, "TRUNCATE stock_movement");
    }
  }

  // M3
  @Test
  void anOrderLowersAVariantOnceAndAKeyIsSpentOnceInABusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      var other = shop(c);
      long ham = CatalogFixtures.firstVariant(c, s.ham());
      long rice = CatalogFixtures.firstVariant(c, s.rice());
      long order =
          DiscrepancyFixtures.delivered(c, s, s.rosa(), DiscrepancyFixtures.ham(s, "2")).id();
      assertEquals(
          1, TestSql.execute(c, MOVE, ham, "-2", "-2", "delivered", order, null, s.tenant()));
      refused(
          c, "stock_movement_one_delivery",
          MOVE, ham, "-2", "-4", "delivered", order, null, s.tenant());
      assertEquals(
          1, TestSql.execute(c, MOVE, rice, "-1", "-1", "delivered", order, null, s.tenant()));

      UUID key = UUID.randomUUID();
      assertEquals(1, TestSql.execute(c, MOVE, ham, "5", "3", "received", null, key, s.tenant()));
      refused(
          c, "stock_movement_key_unique",
          MOVE, rice, "5", "4", "received", null, key, s.tenant());
      long elsewhere = CatalogFixtures.firstVariant(c, other.ham());
      assertEquals(
          1, TestSql.execute(c, MOVE, elsewhere, "5", "5", "received", null, key, other.tenant()));
    }
  }

  // M3
  @Test
  void aMovementHasAKnownReasonAnOrderOnlyWhenDeliveredAndAChangeUnlessItIsACount()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long ham = CatalogFixtures.firstVariant(c, s.ham());
      long order =
          DiscrepancyFixtures.delivered(c, s, s.rosa(), DiscrepancyFixtures.ham(s, "2")).id();
      refused(
          c, "stock_movement_order_check",
          MOVE, ham, "-2", "-2", "delivered", null, null, s.tenant());
      refused(
          c, "stock_movement_order_check", MOVE, ham, "2", "2", "received", order, null, s.tenant());
      refused(
          c, "stock_movement_reason_check",
          MOVE, ham, "2", "2", "correction", null, null, s.tenant());
      refused(
          c, "stock_movement_change_check", MOVE, ham, "0", "0", "received", null, null, s.tenant());
      for (String system : List.of("opening", "count"))
        assertEquals(1, TestSql.execute(c, MOVE, ham, "0", "0", system, null, null, s.tenant()));
      for (String byHand :
          List.of("received", "returned", "damaged", "spoiled", "lost", "own_use"))
        assertEquals(1, TestSql.execute(c, MOVE, ham, "1", "1", byHand, null, null, s.tenant()));
    }
  }

  // M3
  @Test
  void aMovementNamesAVariantAndAnOrderOfItsOwnBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = shop(c);
      var b = shop(c);
      long ofA = CatalogFixtures.firstVariant(c, a.ham());
      long ofB = CatalogFixtures.firstVariant(c, b.ham());
      long orderOfA =
          DiscrepancyFixtures.delivered(c, a, a.rosa(), DiscrepancyFixtures.ham(a, "2")).id();
      refused(
          c, "stock_movement_tenant_id_variant_id_fkey",
          MOVE, ofA, "2", "2", "received", null, null, b.tenant());
      refused(
          c, "stock_movement_tenant_id_order_id_fkey",
          MOVE, ofB, "-2", "-2", "delivered", orderOfA, null, b.tenant());
    }
  }
}
