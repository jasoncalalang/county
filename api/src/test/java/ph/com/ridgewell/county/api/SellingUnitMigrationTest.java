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

/** The selling units migration over rows that exist before it runs (plan PI9, MG2). */
@QuarkusTest
class SellingUnitMigrationTest {
  @Inject AgroalDataSource source;

  private static List<Object> column(Connection c, String sql, Object... args) throws SQLException {
    return TestSql.rows(c, sql, args).stream().map(row -> row.get("v")).toList();
  }

  @Test
  void everyProductGetsItsBaseUnitAtItsPriceAndEveryLineItsProductsBaseUnit() throws Exception {
    try (var scratch = MigrationScratch.before(source, "selling_units")) {
      Connection c = scratch.connection();
      // Its bun is sold by the pc, and every line of it still says kg.
      List<Long> tenants =
          List.of(UnitMigrationTest.business(c, "first"), UnitMigrationTest.business(c, "second"));
      // A renamed unit: what the lines captured before the rename is not touched.
      TestSql.execute(c, "UPDATE unit SET name = 'packet' WHERE code = 'pack'");
      TestSql.execute(c, "SET CONSTRAINTS ALL IMMEDIATE");

      scratch.migrate();

      for (long tenant : tenants) {
        assertEquals(
            List.of("Hamonado pack 1 120.00 true", "Rice kg 1 99.99 true", "Bun pc 1 6.00 true"),
            column(
                c,
                "SELECT p.name || ' ' || u.code || ' ' || s.contains || ' ' || s.price || ' ' ||"
                    + " s.active AS v FROM product p JOIN product_variant v ON v.tenant_id ="
                    + " p.tenant_id AND v.product_id = p.id JOIN selling_unit s ON s.tenant_id ="
                    + " v.tenant_id AND s.variant_id = v.id JOIN unit u ON u.id = s.unit_id WHERE"
                    + " p.tenant_id = ? ORDER BY p.id",
                tenant));
        assertEquals(
            List.of("Hamonado Gold 99.00"),
            column(
                c,
                "SELECT p.name || ' ' || g.name || ' ' || t.price AS v FROM"
                    + " selling_unit_tier_price t JOIN selling_unit s ON s.id = t.selling_unit_id"
                    + " JOIN product_variant v ON v.id = s.variant_id JOIN product p ON p.id ="
                    + " v.product_id JOIN price_tier g ON g.id = t.price_tier_id WHERE"
                    + " t.tenant_id = ?",
                tenant));
        for (String table : List.of("order_line", "quote_line", "discrepancy_line"))
          assertEquals(
              List.of("pack false 1 Hamonado", "kg true 1 Rice", "kg true 1 Bun"),
              column(
                  c,
                  "SELECT l.unit_name || ' ' || l.fractional || ' ' || l.contains || ' ' || p.name"
                      + " AS v FROM "
                      + table
                      + " l JOIN selling_unit s ON s.id = l.selling_unit_id AND s.contains = 1"
                      + " JOIN product_variant v ON v.id = s.variant_id JOIN product p ON p.id ="
                      + " v.product_id AND p.id = l.product_id WHERE l.tenant_id = ? ORDER BY l.id",
                  tenant),
              table);
        for (String table : List.of("order_line", "quote_line"))
          assertEquals(
              List.of("2.000 pack", "1.500 kg", "0.500 kg"),
              column(
                  c,
                  "SELECT base_quantity || ' ' || base_unit_name AS v FROM "
                      + table
                      + " WHERE tenant_id = ? ORDER BY id",
                  tenant),
              table);
      }
      var refusal =
          assertThrows(
              SQLException.class,
              () -> TestSql.execute(c, "UPDATE discrepancy_line SET contains = 2"));
      assertTrue(refusal.getMessage().contains("append-only"), refusal.toString());
    }
  }
}
