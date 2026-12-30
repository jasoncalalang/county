package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The production runs migration over the ledger of the release before it (plan PI13, B2). */
@QuarkusTest
class ProductionMigrationTest {
  @Inject AgroalDataSource source;

  private static final String MOVED =
      "INSERT INTO stock_movement(tenant_id,variant_id,lot_id,change,on_hand_after,reason,order_id,"
          + "actor_user_id,at) SELECT id, ?, ?, ?::numeric, 0, ?, ?, owner_user_id, now() FROM"
          + " business WHERE id = ?";

  /** Every movement there is, by id. */
  private static List<Object> ledger(Connection c) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT id || ' ' || reason || ' ' || change || ' ' || coalesce(lot_id, 0) || ' ' ||"
                + " coalesce(order_id, 0) AS m FROM stock_movement ORDER BY id")
        .stream()
        .map(row -> row.get("m"))
        .toList();
  }

  @Test
  void theLedgerIsKeptAndARowThatNamesNoRunIsStillWritten() throws Exception {
    try (var scratch = MigrationScratch.before(source, "production_runs")) {
      Connection c = scratch.connection();
      var s = StockShop.make(c, "production-migration");
      StockShop.track(c, s.small(), "0");
      StockShop.lots(c, s.tocino());
      long lot = StockShop.lot(c, s.small(), "A1", "2027-02-20", "5");
      long order = s.order(c, "delivered", StockShop.line(s.smallPack(), "2"));
      for (String reason :
          List.of(
              "count", "received", "returned", "damaged", "spoiled", "lost", "own_use", "lotted"))
        TestSql.execute(c, MOVED, s.small(), lot, "1", reason, null, s.tenant());
      TestSql.execute(c, MOVED, s.small(), null, "1", "opening", null, s.tenant());
      TestSql.execute(c, MOVED, s.small(), lot, "-2", "delivered", order, s.tenant());
      var before = ledger(c);
      assertEquals(11, before.size());

      scratch.migrate();

      assertEquals(before, ledger(c));
      assertEquals(
          1, TestSql.execute(c, MOVED, s.small(), null, "3", "received", null, s.tenant()));
    }
  }
}
