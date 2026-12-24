package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.api.ReportFixtures.Line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The units migration over rows that exist before it runs (plan PI9, MG1). */
@QuarkusTest
class UnitMigrationTest {
  @Inject AgroalDataSource source;

  /**
   * A business with a product in each unit, one tier price, and an order, a quote and a delivery
   * report with a line of each; every line of the pc product still says kg, as a quote accepted
   * after a unit change leaves it.
   */
  private static long business(Connection c, String subject) throws SQLException {
    long tenant = TestOwners.createBusiness(c, subject);
    long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
    long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
    long rice = ReportFixtures.product(c, tenant, "Rice", "kg", "99.99");
    long bun = ReportFixtures.product(c, tenant, "Bun", "pc", "6");
    long tier =
        TestSql.id(
            TestSql.one(
                c, "INSERT INTO price_tier(tenant_id,name) VALUES (?,'Gold') RETURNING id", tenant));
    TestSql.execute(
        c,
        "INSERT INTO product_tier_price(tenant_id,product_id,price_tier_id,price) VALUES (?,?,?,99)",
        tenant,
        ham,
        tier);
    LocalDate day = LocalDate.of(2026, 12, 1);
    long order =
        ReportFixtures.order(
            c,
            tenant,
            rosa,
            1,
            "delivered",
            day,
            Instant.parse("2026-11-30T01:00:00Z"),
            false,
            "",
            new Line(ham, "Hamonado", "pack", "2", "120"),
            new Line(rice, "Rice", "kg", "1.5", "99.99"),
            new Line(bun, "Bun", "kg", "0.5", "6"));
    long quote =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
                    + "total) VALUES (?,?,1,now(),current_date,current_date,393) RETURNING id",
                tenant,
                rosa));
    TestSql.execute(
        c,
        "INSERT INTO quote_line(tenant_id,quote_id,product_id,product_name,unit,quantity,price,"
            + "total) SELECT tenant_id, ?, product_id, product_name, unit, quantity, price, total"
            + " FROM order_line WHERE order_id = ? ORDER BY id",
        quote,
        order);
    long report =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO discrepancy_report(tenant_id,order_id,filed_by,filed_at,"
                    + "shortfall_total,idempotency_key) VALUES (?,?,'owner',now(),0,?) RETURNING id",
                tenant,
                order,
                UUID.randomUUID()));
    TestSql.execute(
        c,
        "INSERT INTO discrepancy_line(tenant_id,report_id,product_id,product_name,unit,"
            + "ordered_quantity,received_quantity,price,shortfall_total) SELECT tenant_id, ?,"
            + " product_id, product_name, unit, quantity, quantity, price, 0 FROM order_line WHERE"
            + " order_id = ? ORDER BY id",
        report,
        order);
    return tenant;
  }

  @Test
  void everyBusinessGetsTheThreeUnitsAndEveryRowTheUnitItAlreadyNamed() throws Exception {
    try (var scratch = MigrationScratch.before(source, "units")) {
      Connection c = scratch.connection();
      List<Long> tenants = List.of(business(c, "first"), business(c, "second"));

      scratch.migrate();

      for (long tenant : tenants) {
        assertEquals(UnitFixtures.SEEDED, UnitFixtures.units(c, tenant));
        assertEquals(
            List.of("Hamonado pack", "Rice kg", "Bun pc"),
            TestSql.rows(
                    c,
                    "SELECT p.name || ' ' || u.code AS u FROM product p JOIN unit u ON"
                        + " u.tenant_id = p.tenant_id AND u.id = p.unit_id WHERE p.tenant_id = ?"
                        + " ORDER BY p.id",
                    tenant)
                .stream()
                .map(row -> row.get("u"))
                .toList());
        // The line's own unit, not its product's: the bun was sold by the kg.
        for (String table : List.of("order_line", "quote_line", "discrepancy_line"))
          assertEquals(
              List.of("pack false", "kg true", "kg true"),
              TestSql.rows(
                      c,
                      "SELECT unit_name, fractional FROM "
                          + table
                          + " WHERE tenant_id = ? ORDER BY id",
                      tenant)
                  .stream()
                  .map(UnitFixtures::captured)
                  .toList(),
              table);
      }
      var refusal =
          assertThrows(
              SQLException.class,
              () -> TestSql.execute(c, "UPDATE discrepancy_line SET unit_name = 'Box'"));
      assertTrue(refusal.getMessage().contains("append-only"), refusal.toString());
    }
  }
}
