package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Lots as stored (plan PI12, M1 to M3): what the database holds and refuses. */
@QuarkusTest
class LotSchemaTest {
  @Inject AgroalDataSource source;

  @BeforeEach
  void theSchemaHasLots() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "stock_lot");
    }
  }

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static StockShop shop(Connection c) throws SQLException {
    return StockShop.make(c, "lot-schema-" + UUID.randomUUID());
  }

  private static final String LOT =
      "INSERT INTO stock_lot(tenant_id,level_id,code,expires_on,on_hand,created_at)"
          + " SELECT ?, id, ?, ?::date, ?::numeric, now() FROM stock_level WHERE variant_id = ?";

  private static final String MOVE =
      "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,change,on_hand_after,reason,"
          + "order_id,lot_id,actor_user_id,at) SELECT id, "
          + TestSql.firstBranch("business.id")
          + ", ?, ?::numeric, 0, ?, ?, ?, owner_user_id, now() FROM business WHERE id = ?";

  /** A lot at nothing of a variant of this business; its id. */
  private static long lot(Connection c, StockShop s, long variant, String code)
      throws SQLException {
    return TestSql.id(
        TestSql.one(c, LOT + " RETURNING id", s.tenant(), code, null, "0", variant));
  }

  // M1
  @Test
  void aProductHasNoLotsUntilTheyAreTurnedOnAndALotIsNamedAndNeverBelowNothing()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      assertEquals(
          false,
          TestSql.one(c, "SELECT lots_tracked AS t FROM product WHERE id = ?", s.tocino())
              .get("t"));
      refused(c, "stock_lot_named_check", LOT, s.tenant(), "", null, "0", s.small());
      refused(c, "stock_lot_on_hand_check", LOT, s.tenant(), "A1", null, "-0.001", s.small());
      assertEquals(1, TestSql.execute(c, LOT, s.tenant(), "A1", null, "0", s.small()));
      assertEquals(1, TestSql.execute(c, LOT, s.tenant(), "", "2027-02-20", "5.125", s.small()));
    }
  }

  // M1
  @Test
  void oneLevelHasOneLotOfACodeInAnyCaseAndADate() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      for (String date : new String[] {null, "2027-02-20"}) {
        assertEquals(1, TestSql.execute(c, LOT, s.tenant(), "A1", date, "0", s.small()));
        refused(c, "stock_lot_identity", LOT, s.tenant(), "a1", date, "0", s.small());
        assertEquals(1, TestSql.execute(c, LOT, s.tenant(), "a1", date, "0", s.large()));
      }
      assertEquals(1, TestSql.execute(c, LOT, s.tenant(), "a1", "2027-02-21", "0", s.small()));
      assertEquals(1, TestSql.execute(c, LOT, s.tenant(), "", "2027-02-20", "0", s.small()));
      refused(c, "stock_lot_identity", LOT, s.tenant(), "", "2027-02-20", "0", s.small());
    }
  }

  // M1
  @Test
  void aLotIsUnderALevelOfItsOwnBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      refused(
          c,
          "stock_lot_tenant_id_level_id_fkey",
          LOT, shop(c).tenant(), "A1", null, "0", shop(c).small());
    }
  }

  // M2
  @Test
  void aLotThatMovedIsNeverRemovedAndAnOpeningCountNamesNone() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long lot = lot(c, s, s.small(), "A1");
      refused(
          c, "stock_movement_lot_check",
          MOVE, s.small(), "5", "opening", null, lot, s.tenant());
      assertEquals(
          1, TestSql.execute(c, MOVE, s.small(), "5", "received", null, lot, s.tenant()));
      refused(
          c, "stock_movement_tenant_id_lot_id_fkey", "DELETE FROM stock_lot WHERE id = ?", lot);
    }
  }

  // M3
  @Test
  void aMovementNamesALotOfItsOwnBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = shop(c);
      var b = shop(c);
      long ofA = lot(c, a, a.small(), "A1");
      refused(
          c, "stock_movement_tenant_id_lot_id_fkey",
          MOVE, b.small(), "5", "received", null, ofA, b.tenant());
    }
  }

  // M3
  @Test
  void anOrderLowersEachLotOfAVariantOnceAndTheGoodsWithoutOneOnce() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long order = s.order(c, "delivered", StockShop.line(s.smallPack(), "9"));
      for (Long lot :
          new Long[] {lot(c, s, s.small(), "A1"), lot(c, s, s.small(), "B7"), null}) {
        assertEquals(
            1, TestSql.execute(c, MOVE, s.small(), "-3", "delivered", order, lot, s.tenant()));
        refused(
            c, "stock_movement_one_delivery",
            MOVE, s.small(), "-3", "delivered", order, lot, s.tenant());
      }
    }
  }

  // M3
  @Test
  void theReasonsNowHaveTheOneOfGoodsSortedIntoALotAndNoUnknownOne() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long lot = lot(c, s, s.small(), "A1");
      for (Long bucket : new Long[] {null, lot})
        assertEquals(
            1, TestSql.execute(c, MOVE, s.small(), "3", "lotted", null, bucket, s.tenant()));
      for (String unknown : new String[] {"sorted", "zz_later"})
        refused(
            c, "stock_movement_reason_check",
            MOVE, s.small(), "3", unknown, null, lot, s.tenant());
      refused(
          c, "stock_movement_change_check",
          MOVE, s.small(), "0", "lotted", null, lot, s.tenant());
    }
  }
}
