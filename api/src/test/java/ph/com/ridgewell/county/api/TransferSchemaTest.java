package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Transfers between branches as stored (plan PI15, C-M1): what the database holds and refuses. */
@QuarkusTest
class TransferSchemaTest {
  @Inject AgroalDataSource source;

  private static final String TRANSFER =
      "INSERT INTO stock_transfer(tenant_id,from_branch_id,to_branch_id,note,actor_user_id,at,"
          + "idempotency_key) SELECT id, ?, ?, 'By van', owner_user_id, now(), ? FROM business"
          + " WHERE id = ?";

  private static final String MOVE =
      "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,lot_id,change,on_hand_after,"
          + "reason,transfer_id,actor_user_id,at) SELECT id, ?, ?, ?, ?::numeric, 0, ?, ?,"
          + " owner_user_id, now() FROM business WHERE id = ?";

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  /** A shop with two branches. */
  private record Two(StockShop shop, long main, long cebu) {
    static Two make(Connection c) throws SQLException {
      TestSql.requireTable(c, "stock_transfer");
      var shop = StockShop.make(c, "transfer-schema-" + UUID.randomUUID());
      return new Two(
          shop, BranchFixtures.first(c, shop.tenant()), BranchFixtures.cebu(c, shop.tenant()));
    }

    /** A transfer from the first to the second; its id. */
    long transfer(Connection c) throws SQLException {
      return TestSql.id(
          TestSql.one(
              c, TRANSFER + " RETURNING id", main, cebu, UUID.randomUUID(), shop.tenant()));
    }
  }

  /** Every movement there is, but for the transfer it names. */
  private static List<Object> ledger(Connection c) throws SQLException {
    return TestSql.rows(
            c, "SELECT (to_jsonb(m) - 'transfer_id')::text AS m FROM stock_movement m ORDER BY id")
        .stream()
        .map(row -> row.get("m"))
        .toList();
  }

  @Test
  void theLedgerIsKeptAndARowThatNamesNoTransferIsStillWritten() throws Exception {
    try (var scratch = MigrationScratch.before(source, "stock_transfers")) {
      Connection c = scratch.connection();
      var s = StockShop.make(c, "transfer-migration");
      long cebu = BranchFixtures.cebu(c, s.tenant());
      StockShop.track(c, s.small(), "0");
      StockShop.lots(c, s.tocino());
      StockShop.lotAt(c, BranchFixtures.level(c, cebu, s.small()), "A1", "2027-02-20", "5");
      StockShop.lotAt(c, BranchFixtures.level(c, cebu, s.small()), "A2", null, "0");
      var before = ledger(c);
      assertEquals(2, before.size());
      String received =
          "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,change,on_hand_after,reason,"
              + "actor_user_id,at) SELECT id, ?, ?, 3, 3, 'received', owner_user_id, now() FROM"
              + " business WHERE id = ?";

      scratch.migrate();

      assertEquals(before, ledger(c));
      assertEquals(1, TestSql.execute(c, received, cebu, s.small(), s.tenant()));
    }
  }

  private static MigrationScratch migrated(MigrationScratch scratch) {
    try {
      scratch.migrate();
      return scratch;
    } catch (SQLException | IOException e) {
      throw new AssertionError("the migration failed", e);
    }
  }

  // ADR 0009: the previous release serves while this file runs. A change of a product's unit looks
  // for a movement of it and then records who made it, which names a user and no branch before.
  @Test
  void aRequestThatReadTheMovementsBeforeItRanIsStillRecordedWhileItWaits() throws Exception {
    try (var scratch = MigrationScratch.before(source, "stock_transfers")) {
      Connection c = scratch.connection();
      var s = StockShop.make(c, "transfer-migration-serving");
      scratch.commit();

      BlockedRequest.whileHeld(
          source,
          previous -> {
            scratch.join(previous);
            TestSql.rows(
                previous,
                "SELECT count(*) FROM stock_movement m JOIN product_variant v ON v.id ="
                    + " m.variant_id WHERE v.product_id = ?",
                s.puto());
          },
          previous ->
              TestSql.execute(
                  previous,
                  "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action,product_id)"
                      + " SELECT id, now(), owner_user_id, 'product_updated', ? FROM business"
                      + " WHERE id = ?",
                  s.puto(),
                  s.tenant()),
          true,
          () -> migrated(scratch));

      assertEquals(
          1, TestSql.rows(c, "SELECT id FROM audit_entry WHERE product_id = ?", s.puto()).size());
      TestSql.requireTable(c, "stock_transfer");
    }
  }

  @Test
  void aTransferIsBetweenTwoBranchesUnderAKeyOfItsOwnInTheBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = Two.make(c);
      var b = Two.make(c);
      UUID key = UUID.randomUUID();
      refused(
          c, "stock_transfer_branches_check", TRANSFER, a.cebu(), a.cebu(), key, a.shop().tenant());
      assertEquals(1, TestSql.execute(c, TRANSFER, a.main(), a.cebu(), key, a.shop().tenant()));
      refused(
          c, "stock_transfer_key_unique", TRANSFER, a.cebu(), a.main(), key, a.shop().tenant());
      assertEquals(1, TestSql.execute(c, TRANSFER, b.main(), b.cebu(), key, b.shop().tenant()));
      refused(
          c,
          "null value in column \"idempotency_key\"",
          TRANSFER, a.main(), a.cebu(), null, a.shop().tenant());
    }
  }

  @Test
  void aTransferIsNeverChangedOrRemoved() throws SQLException {
    try (Connection c = source.getConnection()) {
      long transfer = Two.make(c).transfer(c);
      String appendOnly = "stock_transfer is append-only";
      refused(c, appendOnly, "UPDATE stock_transfer SET note = '' WHERE id = ?", transfer);
      refused(c, appendOnly, "DELETE FROM stock_transfer WHERE id = ?", transfer);
      refused(c, "is append-only", "TRUNCATE stock_transfer CASCADE");
    }
  }

  @Test
  void whatATransferMovedNamesItAndNothingElseDoes() throws SQLException {
    try (Connection c = source.getConnection()) {
      var two = Two.make(c);
      var s = two.shop();
      long transfer = two.transfer(c);
      for (String ofOne : new String[] {"transfer_out", "transfer_in"})
        refused(
            c, "stock_movement_transfer_check",
            MOVE, two.main(), s.small(), null, "1", ofOne, null, s.tenant());
      for (String other : new String[] {"received", "count", "lotted"})
        refused(
            c, "stock_movement_transfer_check",
            MOVE, two.main(), s.small(), null, "1", other, transfer, s.tenant());
      assertEquals(
          1,
          TestSql.execute(
              c, MOVE, two.main(), s.small(), null, "-5", "transfer_out", transfer, s.tenant()));
      assertEquals(
          1,
          TestSql.execute(
              c, MOVE, two.cebu(), s.small(), null, "5", "transfer_in", transfer, s.tenant()));
      refused(
          c, "stock_movement_one_of_a_transfer",
          MOVE, two.main(), s.small(), null, "-2", "transfer_out", transfer, s.tenant());
    }
  }

  @Test
  void aTransferItsBranchesAndWhatItMovedAreOfOneBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = Two.make(c);
      var b = Two.make(c);
      UUID key = UUID.randomUUID();
      refused(
          c, "stock_transfer_tenant_id_from_branch_id_fkey",
          TRANSFER, b.main(), a.cebu(), key, a.shop().tenant());
      refused(
          c, "stock_transfer_tenant_id_to_branch_id_fkey",
          TRANSFER, a.main(), b.cebu(), key, a.shop().tenant());
      refused(
          c, "stock_movement_tenant_id_transfer_id_fkey",
          MOVE, b.main(), b.shop().small(), null, "-5", "transfer_out", a.transfer(c),
          b.shop().tenant());
    }
  }
}
