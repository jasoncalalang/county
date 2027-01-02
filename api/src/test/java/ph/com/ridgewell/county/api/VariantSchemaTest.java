package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/**
 * A product's variants, as stored (plan PI10, M1 to M4, M6, M7 and L6): what the database holds and
 * refuses, and what the release before this one writes and leaves behind.
 */
@QuarkusTest
class VariantSchemaTest {
  @Inject AgroalDataSource source;

  private static final List<String> LINES =
      List.of("order_line", "quote_line", "discrepancy_line");

  private static List<Object> values(Connection c, String sql, Object... args) throws SQLException {
    return TestSql.rows(c, sql, args).stream().map(row -> row.get("v")).toList();
  }

  /** The columns of a table so named, as {@code "name type(length) not null default"}. */
  private static List<Object> columns(Connection c, String table, String named) throws SQLException {
    return values(
        c,
        "SELECT column_name || ' ' || data_type || coalesce('(' || character_maximum_length || ')',"
            + " '') || CASE is_nullable WHEN 'NO' THEN ' not null' ELSE '' END || coalesce("
            + " ' ' || split_part(column_default, ':', 1), '') AS v FROM information_schema.columns"
            + " WHERE table_schema = current_schema() AND table_name = ? AND column_name ~ ?"
            + " ORDER BY ordinal_position",
        table,
        named);
  }

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static long business(Connection c) throws SQLException {
    return TestOwners.createBusiness(c, "variant-schema-" + UUID.randomUUID());
  }

  // M1
  @Test
  void aVariantHasALabelAndAFlagALineItsLabelAndAnAuditEntryItsVariant() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("label character varying(40) not null ''", "active boolean not null true"),
          columns(c, "product_variant", "^(label|active)$"));
      for (String table : LINES)
        assertEquals(
            List.of("variant_label character varying(40) not null ''"),
            columns(c, table, "^variant_label$"),
            table);
      assertEquals(List.of("variant_id bigint"), columns(c, "audit_entry", "^variant_id$"));
    }
  }

  // M1
  @Test
  void anAuditEntryPointsOnlyAtAVariantOfItsOwnBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      long a = business(c);
      long b = business(c);
      long ham = CatalogFixtures.product(c, a, "Hamonado", "pack", "120");
      String entry =
          "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action,variant_id) SELECT b.id, now(),"
              + " b.owner_user_id, 'variant_updated', (SELECT v.id FROM product_variant v WHERE"
              + " v.product_id = ?) FROM business b WHERE b.id = ?";
      refused(c, "audit_entry_tenant_id_variant_id_fkey", entry, ham, b);
      assertEquals(1, TestSql.execute(c, entry, ham, a));
    }
  }

  // M2
  @Test
  void aProductHasSeveralVariantsAndNoTwoActiveOnesWithOneLabelInAnyCase() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long ham = CatalogFixtures.product(c, tenant, "Hamonado", "pack", "120");
      CatalogFixtures.variant(c, ham, "500 g", "220");
      String insert =
          "INSERT INTO product_variant(tenant_id,product_id,label,active) VALUES (?,?,?,?)";
      refused(c, "unique_active_variant", insert, tenant, ham, "500 G", true);
      refused(c, "unique_active_variant", insert, tenant, ham, "", true);
      assertEquals(1, TestSql.execute(c, insert, tenant, ham, "500 G", false), "a retired twin");
      long rice = CatalogFixtures.product(c, tenant, "Rice", "kg", "60");
      CatalogFixtures.variant(c, rice, "500 g", "30");
      assertEquals(
          List.of(" true", "500 g true", "500 G false"),
          values(
              c,
              "SELECT label || ' ' || active AS v FROM product_variant WHERE product_id = ?"
                  + " ORDER BY id",
              ham));
    }
  }

  // M3
  @Test
  void whatPi9LeftNullableIsRequiredAndWhatOnlyOlderReleasesReadIsNot() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("unit_id bigint not null"), columns(c, "product", "^unit_id$"));
      String captured = "^(selling_unit_id|unit_name|fractional|base_unit_name)$";
      for (String table : List.of("order_line", "quote_line"))
        assertEquals(
            List.of(
                "unit_name character varying(20) not null",
                "fractional boolean not null",
                "selling_unit_id bigint not null",
                "base_unit_name character varying(20) not null"),
            columns(c, table, captured),
            table);
      assertEquals(
          List.of(
              "unit_name character varying(20) not null",
              "fractional boolean not null",
              "selling_unit_id bigint not null"),
          columns(c, "discrepancy_line", captured));

      assertEquals(
          List.of("unit character varying(4)", "price numeric"),
          columns(c, "product", "^(unit|price)$"));
      for (String table : LINES)
        assertEquals(
            List.of("unit character varying(4)"), columns(c, table, "^unit$"), table);
    }
  }

  private static final String NAMED =
      "('business_seed_units','product_fill_unit','product_has_base','product_copy_base',"
          + "'tier_price_mirror','line_fill_item','line_fill_unit','county_seed_units',"
          + "'county_base_selling_unit')";

  // M4
  @Test
  void nothingCompletesTheWritesOfTheReleasesBeforePi9AndTheGuardsStay() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(),
          values(
              c,
              "SELECT t.tgname AS v FROM pg_trigger t JOIN pg_class r ON r.oid = t.tgrelid WHERE"
                  + " r.relnamespace = current_schema()::regnamespace AND t.tgname IN "
                  + NAMED));
      assertEquals(
          List.of(),
          values(
              c,
              "SELECT proname AS v FROM pg_proc WHERE pronamespace = current_schema()::regnamespace"
                  + " AND proname IN "
                  + NAMED));
      assertEquals(
          List.of(
              "business business_first_branch O",
              // And what tells the open dashboards of a write (ADR 0029).
              "business county_changed O",
              "discrepancy_line county_changed O",
              "discrepancy_line discrepancy_line_append_only O",
              "order_line county_changed O",
              "product county_changed O",
              "product_tier_price county_changed O",
              "quote_line county_changed O"),
          values(
              c,
              "SELECT t.tgrelid::regclass || ' ' || t.tgname || ' ' || t.tgenabled::text AS v FROM"
                  + " pg_trigger t WHERE NOT t.tgisinternal AND t.tgrelid IN"
                  + " ('business'::regclass, 'product'::regclass, 'product_tier_price'::regclass,"
                  + " 'order_line'::regclass, 'quote_line'::regclass,"
                  + " 'discrepancy_line'::regclass) ORDER BY v"));
    }
  }

  // M4
  @Test
  void aBusinessAndAProductInsertedAloneGetNothing() throws SQLException {
    try (Connection c = source.getConnection()) {
      c.setAutoCommit(false);
      long alone = PreviousReleaseFixtures.business(c, "variant-schema-" + UUID.randomUUID());
      TestSql.execute(c, "SET CONSTRAINTS ALL IMMEDIATE");
      assertEquals(List.of(), values(c, "SELECT id AS v FROM unit WHERE tenant_id = ?", alone));

      long tenant = business(c);
      long ham =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO product(tenant_id,name,unit_id,unit,price) VALUES"
                      + " (?,'Hamonado',?,'pack',120) RETURNING id",
                  tenant,
                  UnitFixtures.seeded(c, tenant, "pack")));
      TestSql.execute(c, "SET CONSTRAINTS ALL IMMEDIATE");
      assertEquals(
          List.of(), values(c, "SELECT id AS v FROM product_variant WHERE product_id = ?", ham));
      c.rollback();
    }
  }

  // M4
  @Test
  void aReportsLineStillRefusesAnUpdate() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, "variant-schema-" + UUID.randomUUID());
      var order = DiscrepancyFixtures.delivered(c, s, s.rosa(), DiscrepancyFixtures.ham(s, "10"));
      long report = DiscrepancyFixtures.report(c, s, order, "owner");
      refused(
          c,
          "append-only",
          "UPDATE discrepancy_line SET variant_label = '500 g' WHERE report_id = ?",
          report);
    }
  }

  private static long quote(Connection c, long tenant, long reseller) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
                + "total) VALUES (?,?,1,now(),current_date,current_date,600) RETURNING id",
            tenant,
            reseller));
  }

  private static long report(Connection c, long tenant, long order) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO discrepancy_report(tenant_id,order_id,filed_by,filed_at,shortfall_total,"
                + "idempotency_key) VALUES (?,?,'owner',now(),120,?) RETURNING id",
            tenant,
            order,
            UUID.randomUUID()));
  }

  private static String saved(String method, String path, String body, int status) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .request(method, path)
        .then()
        .statusCode(status)
        .extract()
        .asString();
  }

  private static long idOf(String view) {
    return JsonPath.from(view).getLong("id");
  }

  // L6: a rollback finds them empty, and the release before this one does not read them.
  @Test
  @TestSecurity(
      user = "variant-legacy",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-legacy")})
  void nothingThisReleaseWritesFillsWhatOnlyOlderReleasesRead() throws SQLException {
    try (Connection c = source.getConnection()) {
      CaseShop s = CaseShop.make(c, "variant-legacy");
      String bun = "{\"name\":\"Bun\"," + CatalogFixtures.inUnit("pc") + ",\"price\":6}";
      long product = idOf(saved("POST", "/api/products", bun, 201));
      saved(
          "PUT",
          "/api/products/" + product,
          "{\"name\":\"Ube bun\"," + CatalogFixtures.inUnit("pc") + "}",
          200);
      String base = CatalogFixtures.basePath(product);
      saved("PUT", base, "{\"price\":7,\"active\":true}", 200);
      saved("PUT", base + "/tier-prices/" + s.gold(), "{\"price\":5}", 200);

      String lines =
          "\"lines\":["
              + String.join(
                  ",",
                  SellingUnitOrderingApiTest.by(s.pack(), "5"),
                  SellingUnitOrderingApiTest.by(s.crate(), "2"),
                  SellingUnitOrderingApiTest.by(s.kg(), "0.5"))
              + "]";
      String key = "\"idempotencyKey\":\"%s\"";
      String order = "/api/order/" + s.ben() + "/orders";
      long placed =
          idOf(saved("POST", order, "{" + lines + "," + key.formatted(UUID.randomUUID()) + "}", 201));
      long quote =
          idOf(
              saved(
                  "POST",
                  "/api/quotes",
                  "{\"resellerId\":"
                      + s.base().ben()
                      + ","
                      + lines
                      + ",\"note\":\"\",\"expiresOn\":\"2099-01-01\"}",
                  201));
      saved("POST", "/api/quotes/" + quote + "/send", "", 200);
      saved(
          "POST",
          "/api/order/" + s.ben() + "/quotes/" + quote + "/accept",
          "{" + key.formatted(UUID.randomUUID()) + "}",
          201);
      saved("POST", "/api/orders/" + placed + "/confirm", "", 200);
      saved("POST", "/api/orders/" + placed + "/deliver", "{\"paid\":true}", 200);
      DiscrepancyFixtures.fileAsOwner(
              placed,
              DiscrepancyFixtures.body(
                  SellingUnitDiscrepancyApiTest.by(s.pack(), "1"),
                  SellingUnitDiscrepancyApiTest.by(s.kg(), "0.1")))
          .then()
          .statusCode(201);

      assertEquals(
          List.of(),
          values(
              c,
              "SELECT name AS v FROM product WHERE tenant_id = ? AND (unit IS NOT NULL OR price IS"
                  + " NOT NULL)",
              s.tenant()));
      for (var written : List.of(new Parent("order", 6), new Parent("quote", 3), new Parent("discrepancy", 2))) {
        String of = " FROM " + written.kind() + "_line WHERE tenant_id = ?";
        assertEquals(
            List.of(written.id()), values(c, "SELECT count(*) AS v" + of, s.tenant()), written.kind());
        assertEquals(
            List.of(0L), values(c, "SELECT count(unit) AS v" + of, s.tenant()), written.kind());
      }
      assertEquals(
          List.of(),
          values(c, "SELECT price AS v FROM product_tier_price WHERE tenant_id = ?", s.tenant()));
    }
  }

  // M6: the statements of the release before this one, which writes both homes of a price.
  @Test
  void whatTheReleaseBeforeThisOneWritesIsWholeAndTakesTheDefaults() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long pack = UnitFixtures.seeded(c, tenant, "pack");
      long ham =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO product(active,min_order_quantity,name,price,tenant_id,unit,unit_id)"
                      + " VALUES (true,0,'Hamonado',120,?,'pack',?) RETURNING id",
                  tenant,
                  pack));
      long variant =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO product_variant(product_id,tenant_id) VALUES (?,?) RETURNING id",
                  ham,
                  tenant));
      long base =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO selling_unit(active,contains,price,tenant_id,unit_id,variant_id)"
                      + " VALUES (true,1,120,?,?,?) RETURNING id",
                  tenant,
                  pack,
                  variant));
      long gold = SellingUnitFixtures.tier(c, tenant, "Gold");
      SellingUnitFixtures.tierPrice(c, tenant, base, gold, "100");
      TestSql.execute(
          c,
          "INSERT INTO product_tier_price(price,price_tier_id,product_id,tenant_id) VALUES"
              + " (100,?,?,?)",
          gold,
          ham,
          tenant);
      assertEquals(
          List.of(base + " " + gold + " 100.00"), SellingUnitFixtures.tierPrices(c, ham));
      assertEquals(
          List.of(" true"),
          values(c, "SELECT label || ' ' || active AS v FROM product_variant WHERE id = ?", variant));

      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      long order = PreviousReleaseFixtures.order(c, tenant, rosa, 1);
      long quote = quote(c, tenant, rosa);
      long report = report(c, tenant, order);
      for (var parent :
          List.of(new Parent("order", order), new Parent("quote", quote)))
        TestSql.execute(
            c,
            "INSERT INTO "
                + parent.kind()
                + "_line(base_unit_name,contains,fractional,"
                + parent.kind()
                + "_id,price,product_id,product_name,quantity,selling_unit_id,tenant_id,total,unit,"
                + "unit_name) VALUES ('pack',1,false,?,120,?,'Hamonado',5,?,?,600,'pack','pack')",
            parent.id(),
            ham,
            base,
            tenant);
      TestSql.execute(
          c,
          "INSERT INTO discrepancy_line(contains,fractional,ordered_quantity,price,product_id,"
              + "product_name,received_quantity,report_id,selling_unit_id,shortfall_total,tenant_id,"
              + "unit,unit_name) VALUES (1,false,5,120,?,'Hamonado',4,?,?,120,?,'pack','pack')",
          ham,
          report,
          base,
          tenant);
      for (String table : LINES)
        assertEquals(
            List.of(""),
            values(c, "SELECT variant_label AS v FROM " + table + " WHERE tenant_id = ?", tenant),
            table);
    }
  }

  private record Parent(String kind, long id) {}

  /** The one SQL statement between two markers of {@code deploy/README.md}. */
  private static String statement(String markers) throws IOException {
    String readme = Files.readString(Path.of("../deploy/README.md")).replace("\r\n", "\n");
    String begin = "<!-- " + markers + ":begin -->";
    String end = "<!-- " + markers + ":end -->";
    assertTrue(readme.contains(begin) && readme.contains(end), "deploy/README.md has no " + begin);
    String block = readme.substring(readme.indexOf(begin) + begin.length(), readme.indexOf(end));
    return block.strip().replaceFirst("^```sql\n", "").replaceFirst("\n```$", "");
  }

  private static List<Object> active(Connection c, long... sellingUnits) throws SQLException {
    String ids =
        LongStream.of(sellingUnits).mapToObj(Long::toString).collect(Collectors.joining(","));
    return values(
        c, "SELECT active AS v FROM selling_unit WHERE id IN (" + ids + ") ORDER BY id");
  }

  // M7
  @Test
  void theTwoStatementsOfTheDeployNoteRetireAndRestoreTheUnitsOfRetiredVariants() throws Exception {
    String before = statement("variants-rollback");
    String after = statement("variants-rollforward");
    try (Connection c = source.getConnection()) {
      // Never committed: the statement is about every business of the database.
      c.setAutoCommit(false);
      long tenant = business(c);
      long ham = CatalogFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long sold = CatalogFixtures.variant(c, ham, "250 g", "60");
      long retired = CatalogFixtures.variant(c, ham, "500 g", "220");
      long crate = UnitFixtures.unit(c, tenant, "Case", false);
      long box = UnitFixtures.unit(c, tenant, "Box", false);
      long kept = SellingUnitFixtures.sold(c, sold, crate, 24, "1300");
      long off = SellingUnitFixtures.sold(c, retired, crate, 24, "5000");
      long offAlready = SellingUnitFixtures.sold(c, retired, box, 12, "2600");
      SellingUnitFixtures.retire(c, offAlready);
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", retired);
      var expected =
          values(
              c,
              "SELECT s.id AS v FROM selling_unit s JOIN product_variant v ON v.id = s.variant_id"
                  + " WHERE s.active AND NOT v.active ORDER BY s.id");
      assertTrue(expected.contains(off));

      var ids =
          TestSql.rows(c, before).stream().map(row -> (Object) row.get("id")).sorted().toList();
      assertEquals(expected, ids);
      assertEquals(List.of(true, false, false), active(c, kept, off, offAlready));

      // Pasted without the ids it must not run: it would restore other businesses' selling units.
      var asWritten = c.setSavepoint();
      assertThrows(SQLException.class, () -> TestSql.execute(c, after), after);
      c.rollback(asWritten);
      String placeholder = "<ids kept from the rollback>";
      assertTrue(after.contains(placeholder), after);
      String theirs = ids.stream().map(Object::toString).collect(Collectors.joining(", "));
      TestSql.execute(c, after.replace(placeholder, theirs));
      assertEquals(List.of(true, true, false), active(c, kept, off, offAlready));
      assertEquals(
          ids,
          values(
              c,
              "SELECT s.id AS v FROM selling_unit s JOIN product_variant v ON v.id = s.variant_id"
                  + " WHERE s.active AND NOT v.active ORDER BY s.id"));
      c.rollback();
    }
  }
}
