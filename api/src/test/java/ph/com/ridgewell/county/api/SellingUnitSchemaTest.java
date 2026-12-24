package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.api.ReportFixtures.Line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The units a product is sold by, as stored (plan PI9, M4 and M5): what the database refuses. */
@QuarkusTest
class SellingUnitSchemaTest {
  @Inject AgroalDataSource source;

  @BeforeEach
  void theSchemaHasSellingUnits() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "selling_unit");
    }
  }

  /** A business whose ham is counted in packs, with a Case unit it can also be sold by. */
  record Shop(long tenant, long ham, long base, long caseUnit, long rosa) {}

  private static Shop shop(Connection c) throws SQLException {
    long tenant = TestOwners.createBusiness(c, "selling-schema-" + UUID.randomUUID());
    long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
    return new Shop(
        tenant,
        ham,
        SellingUnitFixtures.base(c, ham),
        UnitFixtures.unit(c, tenant, "Case", false),
        ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567"));
  }

  private static List<String> columns(Connection c, String table, String only) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT column_name || ' ' || data_type || coalesce('(' || character_maximum_length ||"
                + " ')', '') || CASE is_nullable WHEN 'NO' THEN ' not null' ELSE '' END ||"
                + " CASE is_generated WHEN 'ALWAYS' THEN ' generated' ELSE '' END AS col"
                + " FROM information_schema.columns WHERE table_schema = current_schema()"
                + " AND table_name = ? AND column_name ~ ? ORDER BY ordinal_position",
            table,
            only)
        .stream()
        .map(row -> (String) row.get("col"))
        .toList();
  }

  private static void refused(Connection c, String constraint, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(constraint), "refused by another rule: " + refusal);
  }

  @Test
  void theThreeTablesAndTheLinesHaveTheirColumns() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("id bigint not null", "tenant_id bigint not null", "product_id bigint not null"),
          columns(c, "product_variant", "id$"));
      assertEquals(
          List.of(
              "id bigint not null",
              "tenant_id bigint not null",
              "variant_id bigint not null",
              "unit_id bigint not null",
              "contains integer not null",
              "price numeric not null",
              "active boolean not null"),
          columns(c, "selling_unit", "."));
      assertEquals(
          List.of(
              "id bigint not null",
              "tenant_id bigint not null",
              "selling_unit_id bigint not null",
              "price_tier_id bigint not null",
              "price numeric not null"),
          columns(c, "selling_unit_tier_price", "."));
      String added = "^(selling_unit_id|contains|base_quantity|base_unit_name)$";
      for (String table : List.of("order_line", "quote_line"))
        assertEquals(
            List.of(
                "selling_unit_id bigint not null",
                "contains integer not null",
                "base_quantity numeric generated",
                "base_unit_name character varying(20) not null"),
            columns(c, table, added),
            table);
      assertEquals(
          List.of("selling_unit_id bigint not null", "contains integer not null"),
          columns(c, "discrepancy_line", added));
      assertEquals(
          List.of("selling_unit_id bigint"), columns(c, "audit_entry", "^selling_unit_id$"));
    }
  }

  private static final String INSERT =
      "INSERT INTO selling_unit(tenant_id,variant_id,unit_id,contains,price,active)"
          + " SELECT ?, variant_id, ?, ?, ?::numeric, ? FROM selling_unit WHERE id = ?";

  @Test
  void aSellingUnitContainsOneToAThousandAndHasAPrice() throws SQLException {
    try (Connection c = source.getConnection()) {
      Shop s = shop(c);
      for (int contains : new int[] {0, 1001})
        refused(
            c, "selling_unit_contains_check", INSERT, s.tenant(), s.caseUnit(), contains, "1", true, s.base());
      refused(c, "selling_unit_price_check", INSERT, s.tenant(), s.caseUnit(), 24, "0", true, s.base());
      assertEquals(
          1, TestSql.execute(c, INSERT, s.tenant(), s.caseUnit(), 1000, "2400", true, s.base()));
    }
  }

  @Test
  void aVariantHasOneBaseAndIsSoldOnceByEachUnitAndAProductHasSeveralVariants()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      Shop s = shop(c);
      long second = CatalogFixtures.variant(c, s.ham(), "500 g", "220");
      assertEquals(
          List.of("pack 1 120.00 true", "pack 1 220.00 true"), SellingUnitFixtures.of(c, s.ham()));
      SellingUnitFixtures.sold(c, second, s.caseUnit(), 24, "5000");
      refused(c, "one_base_selling_unit", INSERT, s.tenant(), s.caseUnit(), 1, "100", true, s.base());
      TestSql.execute(c, INSERT, s.tenant(), s.caseUnit(), 24, "2400", true, s.base());
      refused(
          c, "unique_active_selling_unit", INSERT, s.tenant(), s.caseUnit(), 12, "1200", true, s.base());
      assertEquals(
          1, TestSql.execute(c, INSERT, s.tenant(), s.caseUnit(), 12, "1200", false, s.base()));
    }
  }

  @Test
  void aSellingUnitATierPriceAndALineStayInTheirOwnBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      Shop a = shop(c);
      Shop b = shop(c);
      // Another business's product, unit, selling unit and tier.
      refused(
          c,
          "product_variant_tenant_id_product_id_fkey",
          "INSERT INTO product_variant(tenant_id,product_id) VALUES (?,?)",
          b.tenant(),
          newProduct(c, a.tenant()));
      refused(
          c,
          "selling_unit_tenant_id_variant_id_fkey",
          INSERT,
          b.tenant(),
          b.caseUnit(),
          24,
          "1",
          true,
          a.base());
      refused(
          c,
          "selling_unit_tenant_id_unit_id_fkey",
          INSERT,
          b.tenant(),
          a.caseUnit(),
          24,
          "1",
          true,
          b.base());
      String price =
          "INSERT INTO selling_unit_tier_price(tenant_id,selling_unit_id,price_tier_id,price)"
              + " VALUES (?,?,?,?::numeric)";
      long goldOfA = SellingUnitFixtures.tier(c, a.tenant(), "Gold");
      long goldOfB = SellingUnitFixtures.tier(c, b.tenant(), "Gold");
      refused(
          c, "selling_unit_tier_price_tenant_id_selling_unit_id_fkey", price, b.tenant(), a.base(), goldOfB, "1");
      refused(
          c, "selling_unit_tier_price_tenant_id_price_tier_id_fkey", price, b.tenant(), b.base(), goldOfA, "1");
      refused(c, "selling_unit_tier_price_price_check", price, a.tenant(), a.base(), goldOfA, "0");
      TestSql.execute(c, price, a.tenant(), a.base(), goldOfA, "99");
      refused(c, "selling_unit_tier_price_unique", price, a.tenant(), a.base(), goldOfA, "98");
      long order = order(c, b);
      refused(c, "order_line_tenant_id_selling_unit_id_fkey", LINE, b.tenant(), order, b.ham(), a.base(), "2", 1);
    }
  }

  /** A product with no variant, held so by dropping the one it was given. */
  private static long newProduct(Connection c, long tenant) throws SQLException {
    long product = ReportFixtures.product(c, tenant, "Tocino", "pack", "110");
    TestSql.execute(
        c,
        "DELETE FROM selling_unit s USING product_variant v WHERE v.id = s.variant_id AND"
            + " v.product_id = ?",
        product);
    TestSql.execute(c, "DELETE FROM product_variant WHERE product_id = ?", product);
    return product;
  }

  private static final String LINE =
      "INSERT INTO order_line(tenant_id,order_id,product_id,product_name,unit,unit_name,fractional,"
          + "base_unit_name,selling_unit_id,quantity,contains,price,total) VALUES"
          + " (?,?,?,'Hamonado','pc','Case',false,'pack',?,?::numeric,?,1,1)";

  private static long order(Connection c, Shop s, Line... lines) throws SQLException {
    return ReportFixtures.order(
        c,
        s.tenant(),
        s.rosa(),
        1,
        "placed",
        LocalDate.of(2026, 12, 28),
        Instant.parse("2026-12-24T01:00:00Z"),
        false,
        "",
        lines);
  }

  @Test
  void aLineStoresItsQuantityInTheBaseUnitAndAnOrderHoldsASellingUnitOnce() throws SQLException {
    try (Connection c = source.getConnection()) {
      Shop s = shop(c);
      long big = SellingUnitFixtures.bigger(c, s.ham(), s.caseUnit(), 1000, "2400");
      long order = order(c, s, new Line(s.ham(), "Hamonado", "pack", "5", "120"));
      assertEquals(1, TestSql.execute(c, LINE, s.tenant(), order, s.ham(), big, "9999", 1000));
      assertEquals(
          List.of(new BigDecimal("5.000"), new BigDecimal("9999000.000")),
          TestSql.rows(
                  c, "SELECT base_quantity FROM order_line WHERE order_id = ? ORDER BY id", order)
              .stream()
              .map(row -> row.get("base_quantity"))
              .toList());
      refused(
          c, "order_line_order_selling_unit_unique", LINE, s.tenant(), order, s.ham(), big, "1", 1000);
      for (int contains : new int[] {0, 1001})
        refused(
            c, "order_line_contains_check", LINE, s.tenant(), order, s.ham(), big, "1", contains);
    }
  }

  // M5
  @Test
  void noConversionPointsAtAnotherSoNoChainOrCycleCanBeStored() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("selling_unit product_variant", "selling_unit unit", "unit business"),
          TestSql.rows(
                  c,
                  "SELECT DISTINCT conrelid::regclass || ' ' || confrelid::regclass AS fk FROM"
                      + " pg_constraint WHERE contype = 'f' AND connamespace ="
                      + " current_schema()::regnamespace AND conrelid IN ('unit'::regclass,"
                      + " 'selling_unit'::regclass) ORDER BY 1")
              .stream()
              .map(row -> row.get("fk"))
              .toList());
    }
  }
}
