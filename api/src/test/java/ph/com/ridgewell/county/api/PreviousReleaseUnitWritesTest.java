package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the release before the units writes on the new schema (ADR 0009, plan PI9 M2): it names no
 * unit id and captures only the four-letter code, and the triggers fill the rest.
 */
@QuarkusTest
class PreviousReleaseUnitWritesTest {
  @Inject AgroalDataSource source;

  @BeforeEach
  void theSchemaHasUnits() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "unit");
    }
  }

  private static long business(Connection c) throws SQLException {
    return TestOwners.createBusiness(c, "unit-shim-" + UUID.randomUUID());
  }

  private static long unitOf(Connection c, long product) throws SQLException {
    return AuditRows.id(
        TestSql.one(c, "SELECT unit_id FROM product WHERE id = ?", product), "unit_id");
  }

  @Test
  void aBusinessInsertedAloneHasTheThreeUnitsOnceItIsCommitted() throws SQLException {
    try (Connection c = source.getConnection()) {
      c.setAutoCommit(false);
      long tenant = business(c);
      c.commit();
      assertEquals(UnitFixtures.SEEDED, UnitFixtures.units(c, tenant));
      c.commit();
    }
  }

  @Test
  void aProductInsertedWithItsBusinessGetsTheUnitOfItsCodeAndTheUnitsAreSeededOnce()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      c.setAutoCommit(false);
      long tenant = business(c);
      long rice = ReportFixtures.product(c, tenant, "Rice", "kg", "99.99");
      c.commit();
      assertEquals(UnitFixtures.seeded(c, tenant, "kg"), unitOf(c, rice));
      assertEquals(UnitFixtures.SEEDED, UnitFixtures.units(c, tenant));
      c.commit();
    }
  }

  @Test
  void anUpdateOfTheCodeAloneMovesTheUnitAndOneOfBothLeavesItAsWritten() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      TestSql.execute(c, "UPDATE product SET unit = 'kg', price = 130 WHERE id = ?", ham);
      assertEquals(UnitFixtures.seeded(c, tenant, "kg"), unitOf(c, ham));
      long tray = UnitFixtures.unit(c, tenant, "Tray", false);
      UnitFixtures.put(c, ham, tray);
      assertEquals(tray, unitOf(c, ham));
      // A save of another field sends the same code again.
      TestSql.execute(c, "UPDATE product SET unit = 'pc', price = 140 WHERE id = ?", ham);
      assertEquals(tray, unitOf(c, ham));
    }
  }

  /** The captured unit of the newest line of each of the three tables. */
  private static List<String> captured(Connection c, long tenant) throws SQLException {
    java.util.ArrayList<String> captured = new java.util.ArrayList<>();
    for (String table : List.of("order_line", "quote_line", "discrepancy_line"))
      captured.add(
          UnitFixtures.captured(
              TestSql.one(
                  c,
                  "SELECT unit_name, fractional FROM "
                      + table
                      + " WHERE tenant_id = ? ORDER BY id DESC LIMIT 1",
                  tenant)));
    return captured;
  }

  /** An order, a quote and a report with one line each, by that release's own statements. */
  private static void sell(
      Connection c, long tenant, long reseller, int number, long product, String unit)
      throws SQLException {
    long order =
        ReportFixtures.order(
            c,
            tenant,
            reseller,
            number,
            "delivered",
            LocalDate.of(2026, 12, 1),
            Instant.parse("2026-11-30T01:00:00Z"),
            false,
            "",
            new Line(product, "Hamonado", unit, "2", "120"));
    long quote =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
                    + "total) VALUES (?,?,?,now(),current_date,current_date,240) RETURNING id",
                tenant,
                reseller,
                number));
    TestSql.execute(
        c,
        "INSERT INTO quote_line(tenant_id,quote_id,product_id,product_name,unit,quantity,price,"
            + "total) VALUES (?,?,?,'Hamonado',?,2,120,240)",
        tenant,
        quote,
        product,
        unit);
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
            + "ordered_quantity,received_quantity,price,shortfall_total) VALUES"
            + " (?,?,?,'Hamonado',?,2,2,120,0)",
        tenant,
        report,
        product,
        unit);
  }

  @Test
  void aLineGetsItsProductsUnitNameAndTheFractionsItsOwnCodeTook() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      UnitFixtures.rename(c, UnitFixtures.seeded(c, tenant, "pack"), "Packet");
      sell(c, tenant, rosa, 1, ham, "pack");
      assertEquals(List.of("Packet false", "Packet false", "Packet false"), captured(c, tenant));

      UnitFixtures.put(c, ham, UnitFixtures.unit(c, tenant, "Tray", false));
      sell(c, tenant, rosa, 2, ham, "pc");
      assertEquals(List.of("Tray false", "Tray false", "Tray false"), captured(c, tenant));

      UnitFixtures.put(c, ham, UnitFixtures.unit(c, tenant, "g", true));
      sell(c, tenant, rosa, 3, ham, "kg");
      assertEquals(List.of("g true", "g true", "g true"), captured(c, tenant));
    }
  }

  @Test
  void aLineInACodeItsProductHasLeftGetsTheUnitEveryBusinessStartedWith() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      UnitFixtures.rename(c, UnitFixtures.seeded(c, tenant, "kg"), "Kilo");
      sell(c, tenant, rosa, 1, ham, "kg");
      assertEquals(List.of("Kilo true", "Kilo true", "Kilo true"), captured(c, tenant));
    }
  }
}
