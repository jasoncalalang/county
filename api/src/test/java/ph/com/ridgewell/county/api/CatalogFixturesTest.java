package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What the fixtures store is whole without a trigger: nothing is made twice or left empty. */
@QuarkusTest
class CatalogFixturesTest {
  @Inject AgroalDataSource source;

  @Test
  void aBusinessHasItsThreeUnitsAndAProductOneVariantWithOneBase() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "fixtures-" + UUID.randomUUID());
      assertEquals(UnitFixtures.SEEDED, UnitFixtures.units(c, tenant));

      long rice = CatalogFixtures.product(c, tenant, "Rice", "kg", "60");
      assertEquals(
          1,
          TestSql.rows(c, "SELECT id FROM product_variant WHERE product_id = ?", rice).size());
      assertEquals(List.of("kg 1 60.00 true"), SellingUnitFixtures.of(c, rice));
      assertEquals(
          UnitFixtures.seeded(c, tenant, "kg"),
          TestSql.one(c, "SELECT unit_id FROM product WHERE id = ?", rice).get("unit_id"));
    }
  }

  @Test
  void aLineOfEachKindHoldsEveryColumnALineCaptures() throws SQLException {
    try (Connection c = source.getConnection()) {
      // Only the fixture may fill the columns: the lines' trigger is off for these rows.
      c.setAutoCommit(false);
      SellingUnitFixtures.lineTriggers(c, "DISABLE");
      var s = DiscrepancyFixtures.shop(c, "fixtures-" + UUID.randomUUID());
      var order =
          DiscrepancyFixtures.delivered(
              c, s, s.rosa(), DiscrepancyFixtures.ham(s, "10"), DiscrepancyFixtures.rice(s, "0.5"));
      long report = DiscrepancyFixtures.report(c, s, order, "owner");
      long quote = ClockFixtures.quote(c, s, 1, "sent", "2026-11-30");
      long ham = SellingUnitFixtures.base(c, s.ham());
      long rice = SellingUnitFixtures.base(c, s.rice());
      SellingUnitFixtures.lineTriggers(c, "ENABLE");
      c.commit();

      String placed =
          "SELECT selling_unit_id || ' ' || unit_name || ' ' || fractional || ' ' || base_unit_name"
              + " AS l FROM ";
      assertEquals(
          List.of(ham + " pack false pack", rice + " kg true kg"),
          lines(c, placed + "order_line WHERE order_id = ? ORDER BY id", order.id()));
      assertEquals(
          List.of(ham + " pack false pack"),
          lines(c, placed + "quote_line WHERE quote_id = ?", quote));
      assertEquals(
          List.of(ham + " pack false"),
          lines(
              c,
              "SELECT selling_unit_id || ' ' || unit_name || ' ' || fractional AS l FROM"
                  + " discrepancy_line WHERE report_id = ?",
              report));
    }
  }

  private static List<Object> lines(Connection c, String sql, long parent) throws SQLException {
    return TestSql.rows(c, sql, parent).stream().map(row -> row.get("l")).toList();
  }
}
