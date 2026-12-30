package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The lots migration over stock that was moved before it runs (plan PI12, M0). */
@QuarkusTest
class LotMigrationTest {
  @Inject AgroalDataSource source;

  /** A movement as the release before this one writes it: it knows no lot. */
  private static void moved(
      Connection c, StockShop s, String reason, String change, String after, Long order)
      throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO stock_movement(tenant_id,variant_id,change,on_hand_after,reason,order_id,"
            + "actor_user_id,at) SELECT id, ?, ?::numeric, ?::numeric, ?, ?, owner_user_id, now()"
            + " FROM business WHERE id = ?",
        s.small(),
        change,
        after,
        reason,
        order,
        s.tenant());
  }

  @Test
  void whatMovedBeforeNamesNoLotAndAnOrderStillLowersAVariantOnce() throws Exception {
    try (var scratch = MigrationScratch.before(source, "lots_and_expiry")) {
      Connection c = scratch.connection();
      var s = StockShop.make(c, "lot-migration");
      StockShop.track(c, s.small(), "11");
      long order = s.order(c, "delivered", StockShop.line(s.smallPack(), "4"));
      moved(c, s, "opening", "10", "10", null);
      moved(c, s, "received", "5", "15", null);
      moved(c, s, "delivered", "-4", "11", order);

      scratch.migrate();

      assertEquals(
          List.of("opening 10 10", "received 5 15", "delivered -4 11"),
          StockShop.movements(c, s.small()));
      assertEquals(
          3L,
          TestSql.one(c, "SELECT count(*) AS n FROM stock_movement WHERE lot_id IS NULL").get("n"));
      assertEquals(
          List.of(false, false, false),
          TestSql.rows(c, "SELECT lots_tracked AS t FROM product").stream()
              .map(row -> row.get("t"))
              .toList());
      var refusal =
          assertThrows(
              SQLException.class, () -> moved(c, s, "delivered", "-4", "7", order));
      assertTrue(refusal.getMessage().contains("stock_movement_one_delivery"), refusal.toString());
    }
  }
}
