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

/** The recipes migration over the selling units of the release before it (plan PI13, A4). */
@QuarkusTest
class RecipeMigrationTest {
  @Inject AgroalDataSource source;

  private static final String REPRICE =
      "UPDATE selling_unit SET price = ?::numeric, active = ? WHERE id = ?";

  /** Every selling unit there is, as {@code "price active"}, by id. */
  private static List<Object> sold(Connection c) throws SQLException {
    return TestSql.rows(c, "SELECT price || ' ' || active AS s FROM selling_unit ORDER BY id")
        .stream()
        .map(row -> row.get("s"))
        .toList();
  }

  private static void refused(Connection c, String rule, String price, boolean active, long id)
      throws SQLException {
    var before = c.setSavepoint();
    var refusal =
        assertThrows(SQLException.class, () -> TestSql.execute(c, REPRICE, price, active, id));
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
    c.rollback(before);
  }

  @Test
  void everyUnitKeepsItsPriceAndOnlyARetiredOneMayHaveNone() throws Exception {
    try (var scratch = MigrationScratch.before(source, "recipes")) {
      Connection c = scratch.connection();
      var s = StockShop.make(c, "recipe-migration");
      TestSql.execute(c, "UPDATE selling_unit SET active = false WHERE id = ?", s.smallCase());
      var before = sold(c);
      assertEquals(
          List.of("120.00 true", "220.00 true", "2700.00 false", "300.00 true", "50.00 true"),
          before);

      scratch.migrate();

      assertEquals(before, sold(c));
      refused(c, "selling_unit_price_check", "0", true, s.kilo());
      refused(c, "selling_unit_price_check", "-0.01", true, s.kilo());
      refused(c, "selling_unit_price_check", "-0.01", false, s.kilo());
      refused(c, "null value in column \"price\"", null, false, s.kilo());
      assertEquals(1, TestSql.execute(c, REPRICE, "0", false, s.kilo()));
      assertEquals(1, TestSql.execute(c, REPRICE, "300", true, s.kilo()));
    }
  }
}
