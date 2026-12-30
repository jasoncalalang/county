package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** The purchasing migration over a business of the release before it (plan PI14, M0). */
@QuarkusTest
class PurchaseMigrationTest {
  @Inject AgroalDataSource source;

  private static Object nextNumber(Connection c, long business) throws SQLException {
    return TestSql.one(
            c, "SELECT next_purchase_number AS n FROM business WHERE id = ?", business)
        .get("n");
  }

  /** The fixture names no column of this migration, so it writes as the previous release does. */
  @Test
  void everyBusinessStartsAtNumberOneAndSoDoesOneThePreviousReleaseMakes() throws Exception {
    try (var scratch = MigrationScratch.before(source, "purchasing")) {
      Connection c = scratch.connection();
      long before = StockShop.make(c, "purchase-migration-before").tenant();

      scratch.migrate();

      assertEquals(1L, nextNumber(c, before));
      long after = StockShop.make(c, "purchase-migration-after").tenant();
      assertEquals(1L, nextNumber(c, after));
    }
  }
}
