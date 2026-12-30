package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;
import static ph.com.ridgewell.county.api.CatalogFixtures.unitId;
import static ph.com.ridgewell.county.api.ImportFixtures.body;
import static ph.com.ridgewell.county.api.ImportFixtures.column;
import static ph.com.ridgewell.county.api.ImportFixtures.postProducts;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The import of products (plan PI8, B1 to B7): each row is checked as {@code POST /products} checks
 * its body, every refused row is named in one answer, and the whole file is created or none of it.
 */
@QuarkusTest
class ProductImportApiTest {
  @Inject AgroalDataSource source;

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  private List<Map<String, Object>> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ImportFixtures.products(c, tenant);
    }
  }

  @Test
  @TestSecurity(
      user = "import-products",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products")})
  void everyRowBecomesAnActiveProductInTheOrderOfTheFile() throws SQLException {
    long tenant = business("import-products");
    postProducts(
            body(
                UUID.randomUUID(),
                product("  Hamonado ", "pack", "120"),
                "{\"name\":\"Longganisa\"," + inUnit("kg") + ",\"price\":95.5,\"minOrderQuantity\":1.5}",
                product("Embutido", "pc", "0.01")))
        .then()
        .statusCode(201)
        .body("created", is(3))
        .body("size()", is(1));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.name", contains("Hamonado", "Longganisa", "Embutido"))
        .body("items.unit", contains("pack", "kg", "pc"))
        .body("items.price", contains(120.00f, 95.50f, 0.01f))
        .body("items.active", contains(true, true, true))
        .body("items.minOrderQuantity", contains(0, 1.5f, 0));
    assertEquals(List.of("120.00", "95.50", "0.01"), column(stored(tenant), "price"));
  }

  private static String product(String name, String unit, String price) {
    return ImportFixtures.product(name, unitId(unit), price);
  }

  private static String good() {
    return product("Good", "pack", "120");
  }

  /** A file whose second row is {@code row}. */
  private static String second(String row) {
    return body(UUID.randomUUID(), good(), row);
  }

  /** Every body B2 refuses, by the key of its error. */
  private static Map<String, List<String>> refusals() {
    String rows = "\"rows\":[" + good() + "]";
    Map<String, List<String>> refused = new LinkedHashMap<>();
    refused.put(
        "idempotencyKey", List.of("{" + rows + "}", "{\"idempotencyKey\":\"key-1\"," + rows + "}"));
    List<String> tooMany = new ArrayList<>();
    long pack = unitId("pack");
    for (int i = 0; i < 501; i++) tooMany.add(ImportFixtures.product("Row " + i, pack, "1"));
    refused.put(
        "rows",
        List.of(
            "{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}",
            body(UUID.randomUUID()),
            body(UUID.randomUUID(), tooMany.toArray(String[]::new))));
    refused.put("rows[1]", List.of(second("null")));
    refused.put(
        "rows[1].name",
        List.of(
            second(product("  ", "pack", "120")),
            second(product("x".repeat(81), "pack", "120")),
            second(product("Nul\\u0000name", "pack", "120")),
            second("{" + inUnit("pack") + ",\"price\":120}")));
    refused.put(
        "rows[1].unitId",
        List.of(
            second("{\"name\":\"No unit\",\"price\":120}"),
            second("{\"name\":\"Code\",\"unit\":\"pack\",\"price\":120}"),
            second("{\"name\":\"Zero\",\"unitId\":0,\"price\":120}"),
            second("{\"name\":\"Text\",\"unitId\":\"tray\",\"price\":120}")));
    refused.put(
        "rows[1].price",
        List.of(
            second("{\"name\":\"No price\"," + inUnit("pack") + "}"),
            second(product("Zero", "pack", "0")),
            second(product("Negative", "pack", "-5")),
            second(product("Centavos", "pack", "1.005")),
            second(product("Ceiling", "pack", "12345678901")),
            second(product("Text", "pack", "\"cheap\""))));
    refused.put(
        "rows[1].active",
        List.of(
            second("{\"name\":\"Active\"," + inUnit("pack") + ",\"price\":1,\"active\":\"perhaps\"}")));
    List<String> minimums = new ArrayList<>();
    for (String[] each :
        new String[][] {{"kg", "-1"}, {"kg", "10000"}, {"kg", "1.0005"}, {"pack", "0.5"}})
      minimums.add(
          second(
              "{\"name\":\"Minimum\","
                  + inUnit(each[0])
                  + ",\"price\":1,\"minOrderQuantity\":"
                  + each[1]
                  + "}"));
    refused.put("rows[1].minOrderQuantity", minimums);
    return refused;
  }

  @Test
  @TestSecurity(
      user = "import-products-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-refused")})
  void aRowASingleCreateWouldRefuseIsRefusedOnItsPathAndNothingIsCreated() throws SQLException {
    long tenant = business("import-products-refused");
    List<String> wrong = new ArrayList<>();
    for (var refusal : refusals().entrySet())
      for (String body : refusal.getValue()) {
        var response = postProducts(body);
        var errors =
            response.statusCode() == 422 ? response.jsonPath().getMap("errors") : Map.of();
        if (!errors.keySet().equals(java.util.Set.of(refusal.getKey())))
          wrong.add(
              refusal.getKey()
                  + " <- "
                  + body.substring(0, Math.min(200, body.length()))
                  + " -> "
                  + response.statusCode()
                  + " "
                  + errors);
      }
    assertEquals(List.of(), wrong);
    assertEquals(List.of(), stored(tenant));
    postProducts(second("{\"name\":\"No unit\",\"price\":120}"))
        .then()
        .body("errors.'rows[1].unitId'", is("Choose a unit"));
    postProducts(body(UUID.randomUUID())).then().body("errors.rows", is("Send 1 to 500 rows"));
    postProducts(second("{\"name\":\"M\"," + inUnit("pc") + ",\"price\":1,\"minOrderQuantity\":0.5}"))
        .then()
        .body(
            "errors.'rows[1].minOrderQuantity'",
            is("Use a whole number: this product is sold by the pc"));
  }

  // Plan PI10, PU1: a file read by a page from before units names each row's unit by its code.
  @Test
  @TestSecurity(
      user = "import-products-code",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-code")})
  void aRowWithTheCodeOfAUnitIsRefusedOnItsUnitAndNoRowIsCreated() throws SQLException {
    long tenant = business("import-products-code");
    postProducts(
            body(
                UUID.randomUUID(), "{\"name\":\"Code\",\"unit\":\"pack\",\"price\":120}", good()))
        .then()
        .statusCode(422)
        .body("errors", is(Map.of("rows[0].unitId", "Choose a unit")));
    assertEquals(List.of(), stored(tenant));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), ImportFixtures.batches(c, tenant));
      assertEquals(
          List.of(), TestSql.rows(c, "SELECT id FROM audit_entry WHERE tenant_id = ?", tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "import-products-most",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-most")})
  void fiveHundredRowsAreAccepted() throws SQLException {
    long tenant = business("import-products-most");
    List<String> rows = new ArrayList<>();
    long pack = unitId("pack");
    for (int i = 0; i < 500; i++) rows.add(ImportFixtures.product("Row " + i, pack, "1"));
    postProducts(body(UUID.randomUUID(), rows.toArray(String[]::new)))
        .then()
        .statusCode(201)
        .body("created", is(500));
    assertEquals(500, stored(tenant).size());
  }

  @Test
  @TestSecurity(
      user = "import-products-errors",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-errors")})
  void everyRefusedRowIsInOneAnswerThatRepeatsNoCellAndTheGoodRowIsNotCreated()
      throws SQLException {
    long tenant = business("import-products-errors");
    var boundary =
        postProducts(
            body(
                UUID.randomUUID(),
                product("Secret ham", "pack", "-77.25"),
                product("Good secret", "pack", "120"),
                product("Secret" + "x".repeat(80), "pack", "120")));
    boundary.then().statusCode(422).contentType("application/problem+json");
    assertEquals(
        java.util.Set.of("rows[0].price", "rows[2].name"),
        boundary.jsonPath().getMap("errors").keySet());
    var rules =
        postProducts(
            body(
                UUID.randomUUID(),
                "{\"name\":\"Secret one\"," + inUnit("pack") + ",\"price\":1,\"minOrderQuantity\":0.25}",
                product("Good secret", "pack", "120"),
                "{\"name\":\"Secret two\"," + inUnit("pc") + ",\"price\":1,\"minOrderQuantity\":7.75}"));
    rules.then().statusCode(422);
    assertEquals(
        java.util.Set.of("rows[0].minOrderQuantity", "rows[2].minOrderQuantity"),
        rules.jsonPath().getMap("errors").keySet());
    for (String answer : List.of(boundary.asString(), rules.asString()))
      for (String cell : List.of("ecret", "77.25", "0.25", "7.75"))
        assertFalse(answer.contains(cell), "the answer repeats " + cell);
    assertEquals(List.of(), stored(tenant));
  }

  @Test
  @TestSecurity(
      user = "import-products-extra",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-extra")})
  void aTenantAnIdOrACreatorNamedInTheBodyChangesNothing() throws SQLException {
    long tenant = business("import-products-extra");
    long other = business("import-products-extra-other-" + UUID.randomUUID());
    String extra = "\"tenantId\":" + other + ",\"id\":1,\"createdBy\":" + other;
    postProducts(
            "{\"idempotencyKey\":\""
                + UUID.randomUUID()
                + "\","
                + extra
                + ",\"rows\":[{\"name\":\"Mine\"," + inUnit("pack") + ",\"price\":1,"
                + extra
                + "}]}")
        .then()
        .statusCode(201);
    assertEquals(List.of("Mine"), column(stored(tenant), "name"));
    assertEquals(List.of(), stored(other));
  }

  @Test
  @TestSecurity(
      user = "import-products-text",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-text")})
  void aFormulaAndSqlAreStoredAsTheTextTheyAre() throws SQLException {
    long tenant = business("import-products-text");
    String formula = "=1+1";
    String sql = "'; drop table product; --";
    postProducts(
            body(UUID.randomUUID(), product(formula, "pack", "1"), product(sql, "pack", "1")))
        .then()
        .statusCode(201);
    assertEquals(List.of(formula, sql), column(stored(tenant), "name"));
  }

  private static final String REPEATED = "This name is in the file more than once";
  private static final String TAKEN = "An active product already has this name";

  private static String inactive(String name) {
    return "{\"name\":\"" + name + "\"," + inUnit("pack") + ",\"price\":1,\"active\":false}";
  }

  @Test
  @TestSecurity(
      user = "import-products-repeated",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-repeated")})
  void aNameRepeatedInTheFileInAnyCaseOrPaddingIsRefusedOnEachLaterRow() throws SQLException {
    long tenant = business("import-products-repeated");
    var response =
        postProducts(
            body(
                UUID.randomUUID(),
                product("Hamonado", "pack", "120"),
                product("Embutido", "pack", "60"),
                product("  HAMONADO ", "pack", "120"),
                product("hamonado", "kg", "99")));
    response.then().statusCode(422);
    assertEquals(
        Map.of("rows[2].name", REPEATED, "rows[3].name", REPEATED),
        response.jsonPath().getMap("errors"));
    assertEquals(List.of(), stored(tenant));
  }

  @Test
  @TestSecurity(
      user = "import-products-taken",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-taken")})
  void aNameAnActiveProductHasIsRefusedOnItsRowAndAnInactiveOneBlocksNothing()
      throws SQLException {
    long tenant = business("import-products-taken");
    try (Connection c = source.getConnection()) {
      ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long old = ReportFixtures.product(c, tenant, "Embutido", "pack", "60");
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", old);
    }
    var response =
        postProducts(
            body(
                UUID.randomUUID(),
                product("Embutido", "pack", "60"),
                product(" hamonADO", "pack", "125")));
    response.then().statusCode(422);
    assertEquals(Map.of("rows[1].name", TAKEN), response.jsonPath().getMap("errors"));
    assertEquals(2, stored(tenant).size());
    postProducts(body(UUID.randomUUID(), product("Embutido", "pack", "60")))
        .then()
        .statusCode(201);
    assertEquals(
        List.of("Hamonado", "Embutido", "Embutido"), column(stored(tenant), "name"));
  }

  @Test
  @TestSecurity(
      user = "import-products-inactive",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-inactive")})
  void aRowCreatedInactiveNeitherBlocksANameNorIsBlockedByOne() throws SQLException {
    long tenant = business("import-products-inactive");
    postProducts(
            body(
                UUID.randomUUID(),
                inactive("Hamonado"),
                product("Hamonado", "pack", "120"),
                inactive("hamonado")))
        .then()
        .statusCode(201)
        .body("created", is(3));
    postProducts(body(UUID.randomUUID(), inactive("Hamonado"))).then().statusCode(201);
    assertEquals(List.of(false, true, false, false), column(stored(tenant), "active"));
  }

  @Test
  @TestSecurity(
      user = "import-products-first",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-first")})
  void aRowHasOneMessageTheUnitThenTheFileThenTheListAndEveryRowIsInTheAnswer()
      throws SQLException {
    long tenant = business("import-products-first");
    try (Connection c = source.getConnection()) {
      ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
    }
    var response =
        postProducts(
            body(
                UUID.randomUUID(),
                product("Hamonado", "pack", "120"),
                product("Hamonado", "pack", "120"),
                "{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"price\":1,"
                    + "\"minOrderQuantity\":0.5}"));
    response.then().statusCode(422);
    assertEquals(
        Map.of(
            "rows[0].name", TAKEN,
            "rows[1].name", REPEATED,
            "rows[2].minOrderQuantity",
                "Use a whole number: this product is sold by the pack"),
        response.jsonPath().getMap("errors"));
  }

  /** The imports a business has finished, as stored. */
  private List<Map<String, Object>> batches(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ImportFixtures.batches(c, tenant);
    }
  }

  @Test
  @TestSecurity(
      user = "import-products-replay",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-replay")})
  void theSameKeyAgainIsTheFirstAnswerAndCreatesNothingWhateverTheRows() throws SQLException {
    long tenant = business("import-products-replay");
    UUID key = UUID.randomUUID();
    String file = body(key, product("Hamonado", "pack", "120"), product("Embutido", "pack", "60"));
    postProducts(file).then().statusCode(201).body("created", is(2));
    postProducts(file).then().statusCode(200).body("created", is(2)).body("size()", is(1));
    postProducts(body(key, product("Longganisa", "kg", "95")))
        .then()
        .statusCode(200)
        .body("created", is(2));
    assertEquals(List.of("Hamonado", "Embutido"), column(stored(tenant), "name"));
    var batches = batches(tenant);
    assertEquals(1, batches.size());
    assertEquals("products", batches.getFirst().get("kind"));
    assertEquals(key, batches.getFirst().get("idempotency_key"));
    assertEquals(2, batches.getFirst().get("created_count"));
    try (Connection c = source.getConnection()) {
      assertEquals(AuditRows.owner(c, tenant), batches.getFirst().get("created_by_user_id"));
    }
  }

  @Test
  @TestSecurity(
      user = "import-products-other-kind",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-other-kind")})
  void theKeyOfAnImportOfResellersIsAConflictThatShowsNothing() throws SQLException {
    long tenant = business("import-products-other-kind");
    UUID key = UUID.randomUUID();
    try (Connection c = source.getConnection()) {
      ImportFixtures.batch(c, tenant, "resellers", key, 7);
    }
    var response = postProducts(body(key, product("Hamonado", "pack", "120")));
    response.then().statusCode(409).body("detail", is("Idempotency key already used"));
    assertFalse(response.asString().contains("7"), response.asString());
    assertEquals(List.of(), stored(tenant));
    postProducts(body(UUID.randomUUID(), product("Hamonado", "pack", "120")))
        .then()
        .statusCode(201);
  }

  /** A row on a unit by its id; {@code minimum} is raw JSON. */
  private static String onUnit(String name, long unit, String minimum) {
    return ProductUnitApiTest.body(name, ProductUnitApiTest.by(unit), minimum);
  }

  /** The two units of a business that imports by unit: Tray, whole, and Bundle, retired. */
  private record Units(long tenant, long tray, long bundle) {}

  private Units units(String subject) throws SQLException {
    long tenant = business(subject);
    try (Connection c = source.getConnection()) {
      long bundle = UnitFixtures.unit(c, tenant, "Bundle", false);
      TestSql.execute(
          c, "UPDATE unit SET active = false WHERE id = ? OR tenant_id = ? AND code = 'pc'", bundle, tenant);
      return new Units(tenant, UnitFixtures.unit(c, tenant, "Tray", false), bundle);
    }
  }

  // Plan PI9, P4
  @Test
  @TestSecurity(
      user = "import-products-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-units")})
  void aRowIsCreatedOnTheUnitItNamesAndRecordedAsASingleCreateIs() throws SQLException {
    Units u = units("import-products-units");
    postProducts(
            body(UUID.randomUUID(), onUnit("Siomai", u.tray(), "2"), product("Rice", "kg", "60")))
        .then()
        .statusCode(201);
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.unit", contains("Tray", "kg"))
        .body("items.unitId[0]", is((int) u.tray()))
        .body("items.minOrderQuantity", contains(2, 0))
        // Plan PI9, U1
        .body("items[0].sellingUnits.unit", contains("Tray"))
        .body("items[0].sellingUnits.contains", contains(1))
        .body("items[0].sellingUnits.price", contains(120.0f))
        .body("items[1].sellingUnits.unit", contains("kg"))
        .body("items[1].sellingUnits.price", contains(60.0f));
    try (Connection c = source.getConnection()) {
      var entries = AuditRows.entries(c, u.tenant());
      assertEquals("product_created", entries.getFirst().get("action"));
      assertEquals(
          List.of(
              "name null -> Siomai",
              "unit null -> Tray",
              "price null -> 120.00",
              "active null -> true",
              "min_order_quantity null -> 2"),
          AuditRows.changes(c, TestSql.id(entries.getFirst())));
    }
  }

  // Plan PI9, P4
  @Test
  @TestSecurity(
      user = "import-products-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-retired")})
  void aRowOnARetiredUnitOrUnderAWholeUnitsMinimumIsNamedWithEveryOtherBadRow()
      throws SQLException {
    Units u = units("import-products-retired");
    var response =
        postProducts(
            body(
                UUID.randomUUID(),
                onUnit("Siomai", u.tray(), "2"),
                onUnit("Lumpia", u.bundle(), "0.5"),
                product("Embutido", "pc", "60"),
                onUnit("Kikiam", u.tray(), "0.5"),
                // Its unit is named, and that is all: its name repeats too.
                onUnit("siomai", u.bundle(), "0")));
    response.then().statusCode(422).contentType("application/problem+json");
    String retired = "This unit is retired";
    assertEquals(
        Map.of(
            "rows[1].unitId",
            retired,
            "rows[2].unitId",
            retired,
            "rows[3].minOrderQuantity",
            "Use a whole number: this product is sold by the Tray",
            "rows[4].unitId",
            retired),
        response.jsonPath().getMap("errors"));
    assertEquals(List.of(), stored(u.tenant()));
  }

  // Plan PI10, G1
  @Test
  @TestSecurity(
      user = "import-products-variant",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-variant")})
  void anImportedProductHasOneVariantWithoutALabelAndCanBeOrdered() throws SQLException {
    long tenant = business("import-products-variant");
    String row = product("Hamonado", "pack", "120");
    postProducts(
            body(
                UUID.randomUUID(),
                row.replace("}", ",\"variant\":\"250 g\",\"variants\":[{\"label\":\"500 g\"}]}")))
        .then()
        .statusCode(201);
    var imported =
        given()
            .basePath("")
            .get("/api/products")
            .then()
            .statusCode(200)
            .body("items[0].variants.label", contains(""))
            .body("items[0].variants.active", contains(true))
            .body("items[0].sellingUnits.unit", contains("pack"))
            .extract()
            .jsonPath();
    String token;
    try (Connection c = source.getConnection()) {
      token =
          ReportFixtures.token(c, ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567"));
    }
    SellingUnitOrderingApiTest.place(
            token,
            SellingUnitOrderingApiTest.by(imported.getLong("items[0].sellingUnits[0].id"), "2"))
        .then()
        .statusCode(201)
        .body("lines.variantLabel", contains(""))
        .body("total", is(240.0f));
  }

  // Plan PI13, A14
  @Test
  @TestSecurity(
      user = "import-products-not-for-sale",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-products-not-for-sale")})
  void aRowHasAPriceAndTheNameOfAProductThatIsNotForSaleIsTaken() throws SQLException {
    long tenant = business("import-products-not-for-sale");
    try (Connection c = source.getConnection()) {
      RecipeShop.notForSale(c, tenant, "Flour", "kg");
    }
    var before = stored(tenant);
    var unpriced =
        postProducts(
            body(UUID.randomUUID(), "{\"name\":\"Pork\"," + inUnit("kg") + ",\"active\":false}"));
    unpriced.then().statusCode(422).body("errors.keySet()", contains("rows[0].price"));
    var taken = postProducts(body(UUID.randomUUID(), product("flour", "kg", "50")));
    taken.then().statusCode(422);
    assertEquals(Map.of("rows[0].name", TAKEN), taken.jsonPath().getMap("errors"));
    assertEquals(before, stored(tenant));
  }
}
