package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;
import static ph.com.ridgewell.county.api.CatalogFixtures.basePath;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;
import static ph.com.ridgewell.county.api.CatalogFixtures.unitId;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Invitations;

/** Real PostgreSQL fixtures let each test use distinct owners without relying on test order. */
@QuarkusTest
class IsolationApiTest {
  @Inject AgroalDataSource dataSource;
  @Inject TestClock clock;
  @Inject Invitations invitations;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  record Fixture(long tenant, long product, long reseller, String token) {}

  private Fixture fixture(String subject) throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      long product = CatalogFixtures.product(c, tenant, "Hamonado", "pack", "120");
      String token = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
      long reseller =
          insert(
              c,
              "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
                  + TestSql.firstBranch(tenant)
                  + ",'Rosa', '+639171234567',?) RETURNING id",
              tenant,
              token);
      return new Fixture(tenant, product, reseller, token);
    }
  }

  private long insert(Connection c, String sql, Object... values) throws SQLException {
    try (var statement = c.prepareStatement(sql)) {
      for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
      try (var rs = statement.executeQuery()) {
        assertTrue(rs.next());
        return rs.getLong(1);
      }
    }
  }

  private String order(long product, int quantity, String key) {
    return "{\"lines\":[{"
        + baseOf(product)
        + ",\"quantity\":"
        + quantity
        + "}],\"note\":\"\",\"idempotencyKey\":\""
        + key
        + "\"}";
  }

  private long place(Fixture f, String key) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(order(f.product, 1, key))
        .post("/api/order/" + f.token + "/orders")
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getLong("id");
  }

  @Test
  @TestSecurity(
      user = "isolation-foreign",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-foreign")})
  void foreignTenantReadsAndWritesAreNotFound() throws SQLException {
    fixture("isolation-foreign");
    Fixture other = fixture("foreign-" + UUID.randomUUID());
    long id = place(other, UUID.randomUUID().toString());
    given().basePath("").get("/api/orders/" + id).then().statusCode(404);
    for (String action : new String[] {"confirm", "cancel", "mark-paid"})
      given().basePath("").post("/api/orders/" + id + "/" + action).then().statusCode(404);
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"paid\":true}")
        .post("/api/orders/" + id + "/deliver")
        .then()
        .statusCode(404);
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Changed\"," + inUnit("pack") + ",\"active\":false}")
        .put("/api/products/" + other.product)
        .then()
        .statusCode(404);
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Changed\",\"mobile\":\"09171234568\"}")
        .put("/api/resellers/" + other.reseller)
        .then()
        .statusCode(404);
    for (String action : new String[] {"block", "unblock", "reissue-link"})
      given()
          .basePath("")
          .post("/api/resellers/" + other.reseller + "/" + action)
          .then()
          .statusCode(404);
    given()
        .basePath("")
        .get("/api/order/" + other.token + "/orders/" + id)
        .then()
        .statusCode(200)
        .body("status", is("placed"));
  }

  @Test
  @TestSecurity(
      user = "isolation-link-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-link-b")})
  void anotherTenantCannotReissueOrSeeALink() throws SQLException {
    Fixture own = fixture("isolation-link-b");
    Fixture other = fixture("link-a-" + UUID.randomUUID());
    Object expiry;
    try (var c = dataSource.getConnection()) {
      expiry =
          TestSql.one(c, "SELECT token_expires_at AS at FROM reseller WHERE id=?", other.reseller)
              .get("at");
    }

    given()
        .basePath("")
        .post("/api/resellers/" + other.reseller + "/reissue-link")
        .then()
        .statusCode(404);

    try (var c = dataSource.getConnection()) {
      var row =
          TestSql.one(
              c, "SELECT token, token_expires_at AS at FROM reseller WHERE id=?", other.reseller);
      assertEquals(other.token, row.get("token"));
      assertEquals(expiry, row.get("at"));
    }
    String list =
        given()
            .basePath("")
            .get("/api/resellers")
            .then()
            .statusCode(200)
            .body("items.id", hasItem((int) own.reseller))
            .body("items.id", not(hasItem((int) other.reseller)))
            .extract()
            .asString();
    assertFalse(list.contains(other.token));
    given().basePath("").get("/api/order/" + other.token).then().statusCode(200);
  }

  @Test
  void reissuingALinkRequiresSignIn() throws SQLException {
    Fixture f = fixture("link-anon-" + UUID.randomUUID());

    given()
        .basePath("")
        .post("/api/resellers/" + f.reseller + "/reissue-link")
        .then()
        .statusCode(401);

    given().basePath("").get("/api/order/" + f.token).then().statusCode(200);
  }

  @Test
  void publicOrderingDoesNotRequireOwnerAuthenticationAndResellersAreIsolated()
      throws SQLException {
    Fixture f = fixture("public-" + UUID.randomUUID());
    String secondToken = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    try (var c = dataSource.getConnection()) {
      insert(
          c,
          "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
              + TestSql.firstBranch(f.tenant)
              + ",'Ben', '+639171234568',?) RETURNING id",
          f.tenant,
          secondToken);
    }
    given().basePath("").get("/api/order/" + f.token).then().statusCode(200);
    String key = UUID.randomUUID().toString();
    long id = place(f, key);
    given().basePath("").get("/api/order/" + f.token + "/orders/" + id).then().statusCode(200);
    given().basePath("").get("/api/order/" + secondToken + "/orders/" + id).then().statusCode(404);
    given()
        .basePath("")
        .post("/api/order/" + secondToken + "/orders/" + id + "/cancel")
        .then()
        .statusCode(404);
    // An idempotency key is not a credential for the original reseller's order.
    given()
        .basePath("")
        .contentType("application/json")
        .body(order(f.product, 1, key))
        .post("/api/order/" + secondToken + "/orders")
        .then()
        .statusCode(409);
    given()
        .basePath("")
        .get("/api/order/" + f.token + "/orders/" + id)
        .then()
        .statusCode(200)
        .body("status", is("placed"));
    given().basePath("").get("/api/products").then().statusCode(401);
  }

  @Test
  @TestSecurity(
      user = "isolation-revoke",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-revoke")})
  void blockedAndReissuedTokensCannotReadWriteOrReplay() throws SQLException {
    Fixture f = fixture("isolation-revoke");
    String key = UUID.randomUUID().toString();
    long id = place(f, key);
    given().basePath("").post("/api/resellers/" + f.reseller + "/block").then().statusCode(200);
    assertTokenDead(f.token, f.product, key, id);
    given().basePath("").post("/api/resellers/" + f.reseller + "/unblock").then().statusCode(200);
    given().basePath("").get("/api/order/" + f.token).then().statusCode(200);
    String replacement =
        given()
            .basePath("")
            .post("/api/resellers/" + f.reseller + "/reissue-link")
            .then()
            .statusCode(200)
            .extract()
            .path("token");
    assertNotEquals(f.token, replacement);
    assertTokenDead(f.token, f.product, key, id);
    given().basePath("").get("/api/order/" + replacement).then().statusCode(200);
  }

  private int cancelByReseller(Fixture f, long order) {
    return given()
        .basePath("")
        .post("/api/order/" + f.token + "/orders/" + order + "/cancel")
        .then()
        .extract()
        .statusCode();
  }

  @Test
  @TestSecurity(
      user = "isolation-history-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-history-b")})
  void anotherTenantsOwnerCannotReadOrderHistory() throws SQLException {
    Fixture b = fixture("isolation-history-b");
    Fixture a = fixture("history-a-" + UUID.randomUUID());
    long orderA = place(a, UUID.randomUUID().toString());
    assertEquals(200, cancelByReseller(a, orderA));
    // A's order has its event, read through A's link.
    given()
        .basePath("")
        .get("/api/order/" + a.token + "/orders/" + orderA)
        .then()
        .statusCode(200)
        .body("events", hasSize(1));

    given().basePath("").get("/api/orders/" + orderA).then().statusCode(404);

    // B's own order carries only B's event, none of A's.
    long orderB = place(b, UUID.randomUUID().toString());
    assertEquals(200, cancelByReseller(b, orderB));
    given()
        .basePath("")
        .get("/api/orders/" + orderB)
        .then()
        .statusCode(200)
        .body("events", hasSize(1));
    try (var c = dataSource.getConnection()) {
      assertEquals(
          1L,
          TestSql.one(c, "SELECT count(*) AS n FROM order_event WHERE tenant_id=?", b.tenant)
              .get("n"));
    }
  }

  @Test
  void anotherResellersLinkCannotReadOrderHistory() throws SQLException {
    Fixture f = fixture("history-reseller-" + UUID.randomUUID());
    String otherToken = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    try (var c = dataSource.getConnection()) {
      insert(
          c,
          "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
              + TestSql.firstBranch(f.tenant)
              + ",'Ben', '+639171234568',?) RETURNING id",
          f.tenant,
          otherToken);
    }
    long order = place(f, UUID.randomUUID().toString());
    assertEquals(200, cancelByReseller(f, order));
    given()
        .basePath("")
        .get("/api/order/" + f.token + "/orders/" + order)
        .then()
        .statusCode(200)
        .body("events", hasSize(1));

    given().basePath("").get("/api/order/" + otherToken + "/orders/" + order).then().statusCode(404);
    given()
        .basePath("")
        .post("/api/order/" + otherToken + "/orders/" + order + "/cancel")
        .then()
        .statusCode(404);
    given()
        .basePath("")
        .get("/api/order/" + f.token + "/orders/" + order)
        .then()
        .body("events", hasSize(1));
  }

  private void assertTokenDead(String token, long product, String key, long order) {
    given().basePath("").get("/api/order/" + token).then().statusCode(404);
    given().basePath("").get("/api/order/" + token + "/orders/" + order).then().statusCode(404);
    given()
        .basePath("")
        .post("/api/order/" + token + "/orders/" + order + "/cancel")
        .then()
        .statusCode(404);
    given()
        .basePath("")
        .contentType("application/json")
        .body(order(product, 1, key))
        .post("/api/order/" + token + "/orders")
        .then()
        .statusCode(404);
  }

  @Test
  @TestSecurity(
      user = "isolation-validation",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-validation")})
  void validatesPricesMobilesQuantitiesAndInactiveProducts() throws SQLException {
    Fixture f = fixture("isolation-validation");
    for (String price : new String[] {"0", "-1", "0.001", "10000000000"}) {
      given()
          .basePath("")
          .contentType("application/json")
          .body("{\"name\":\"Bad price\"," + inUnit("pack") + ",\"price\":" + price + "}")
          .post("/api/products")
          .then()
          .statusCode(422);
    }
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Bad mobile\",\"mobile\":\"not a number\"}")
        .post("/api/resellers")
        .then()
        .statusCode(422);
    for (int qty : new int[] {-1, 0, 10000})
      given()
          .basePath("")
          .contentType("application/json")
          .body(order(f.product, qty, UUID.randomUUID().toString()))
          .post("/api/order/" + f.token + "/orders")
          .then()
          .statusCode(422);
    String duplicate =
        "{\"lines\":[{"
            + baseOf(f.product)
            + ",\"quantity\":1},{"
            + baseOf(f.product)
            + ",\"quantity\":2}],\"idempotencyKey\":\""
            + UUID.randomUUID()
            + "\"}";
    given()
        .basePath("")
        .contentType("application/json")
        .body(duplicate)
        .post("/api/order/" + f.token + "/orders")
        .then()
        .statusCode(422);
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"active\":false}")
        .put("/api/products/" + f.product)
        .then()
        .statusCode(200);
    given()
        .basePath("")
        .contentType("application/json")
        .body(order(f.product, 1, UUID.randomUUID().toString()))
        .post("/api/order/" + f.token + "/orders")
        .then()
        .statusCode(422);
  }

  @Test
  @TestSecurity(
      user = "isolation-fractional",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-fractional")})
  void anotherTenantsFractionalLinesAreNotInTheProductionRun() throws SQLException {
    Fixture own = fixture("isolation-fractional");
    Fixture other = fixture("fractional-foreign-" + UUID.randomUUID());
    String date;
    try (Connection c = dataSource.getConnection()) {
      for (Fixture f : new Fixture[] {own, other})
        UnitFixtures.put(c, f.product, UnitFixtures.seeded(c, f.tenant, "kg"));
      long mine = placeFraction(own, "0.5");
      long theirs = placeFraction(other, "1.5");
      date = TestSql.one(c, "SELECT delivery_date::text AS d FROM sales_order WHERE id=?", mine)
          .get("d").toString();
      TestSql.execute(
          c,
          "UPDATE sales_order SET status='confirmed', confirmed_at=now() WHERE id IN (?,?)",
          mine,
          theirs);
    }
    given()
        .basePath("")
        .get("/api/production-run?date=" + date)
        .then()
        .statusCode(200)
        .body("lines", hasSize(1))
        .body("lines[0].productId", is((int) own.product))
        .body("lines[0].quantity", is(0.5f))
        .body("lines[0].orderCount", is(1));
  }

  private long placeFraction(Fixture f, String quantity) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"lines\":[{"
                + baseOf(f.product)
                + ",\"quantity\":"
                + quantity
                + "}],\"idempotencyKey\":\""
                + UUID.randomUUID()
                + "\"}")
        .post("/api/order/" + f.token + "/orders")
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getLong("id");
  }

  @Test
  @TestSecurity(
      user = "isolation-settings",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-settings")})
  void savingSettingsChangesOnlyTheCallersBusiness() throws SQLException {
    Fixture own = fixture("isolation-settings");
    Fixture other = fixture("settings-foreign-" + UUID.randomUUID());

    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Renamed\",\"cutoff\":\"15:00\",\"deliveryDays\":[2]}")
        .put("/api/settings")
        .then()
        .statusCode(200)
        .body("id", is((int) own.tenant))
        .body("name", is("Renamed"));
    given()
        .basePath("")
        .get("/api/settings")
        .then()
        .statusCode(200)
        .body("id", is((int) own.tenant))
        .body("name", is("Renamed"));

    try (Connection c = dataSource.getConnection()) {
      var row =
          TestSql.one(c, "SELECT name, cutoff::text AS cutoff FROM business WHERE id=?", other.tenant);
      assertEquals("Fixture business", row.get("name"));
      assertEquals("16:00:00", row.get("cutoff"));
    }
  }

  @Test
  @TestSecurity(
      user = "isolation-create-scope",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-create-scope")})
  void aTenantIdInACreateBodyCannotPlaceTheRecordInAnotherBusiness() throws SQLException {
    Fixture own = fixture("isolation-create-scope");
    Fixture other = fixture("create-foreign-" + UUID.randomUUID());
    for (String[] create :
        new String[][] {
          {"/api/products", "\"name\":\"Planted\"," + inUnit("pack") + ",\"price\":1", "product"},
          {"/api/price-tiers", "\"name\":\"Planted\"", "price_tier"}
        }) {
      int status =
          given()
              .basePath("")
              .contentType("application/json")
              .body("{\"tenantId\":" + other.tenant + "," + create[1] + "}")
              .post(create[0])
              .statusCode();
      // Rejecting the unknown field or ignoring it are both safe; obeying it is not.
      assertTrue(status == 201 || status == 400 || status == 422, create[0] + " " + status);
      try (Connection c = dataSource.getConnection()) {
        assertEquals(
            0L,
            TestSql.one(
                    c,
                    "SELECT count(*) AS n FROM " + create[2] + " WHERE tenant_id=? AND name='Planted'",
                    other.tenant)
                .get("n"),
            create[0]);
        if (status == 201)
          assertEquals(
              1L,
              TestSql.one(
                      c,
                      "SELECT count(*) AS n FROM "
                          + create[2]
                          + " WHERE tenant_id=? AND name='Planted'",
                      own.tenant)
                  .get("n"),
              create[0]);
      }
    }
  }

  @Test
  @TestSecurity(
      user = "isolation-request-scope",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-request-scope")})
  void callerSuppliedTenantCannotInfluenceOwnerOrTokenScope() throws SQLException {
    Fixture own = fixture("isolation-request-scope");
    Fixture other = fixture("scope-foreign-" + UUID.randomUUID());
    // Query/header tenant hints must never change the identity-derived scope.
    given()
        .basePath("")
        .queryParam("tenantId", other.tenant)
        .header("X-Tenant-Id", other.tenant)
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.id", hasItem((int) own.product))
        .body("items.id", not(hasItem((int) other.product)));
    // Neither an owner credential nor a foreign product ID can cross the token's tenant.
    given()
        .basePath("")
        .contentType("application/json")
        .body(order(other.product, 1, UUID.randomUUID().toString()))
        .post("/api/order/" + own.token + "/orders")
        .then()
        .statusCode(404);
    String key = UUID.randomUUID().toString();
    String body =
        order(own.product, 1, key)
            .replace("{\"lines\"", "{\"tenantId\":" + other.tenant + ",\"lines\"");
    var response =
        given()
            .basePath("")
            .contentType("application/json")
            .body(body)
            .post("/api/order/" + own.token + "/orders");
    // Rejecting unknown fields or ignoring the hint are both safe; accepting it as authority is
    // not.
    assertTrue(
        response.statusCode() == 201
            || response.statusCode() == 400
            || response.statusCode() == 422);
    if (response.statusCode() == 201) {
      long id = response.jsonPath().getLong("id");
      try (var c = dataSource.getConnection();
          var s = c.prepareStatement("SELECT tenant_id FROM sales_order WHERE id=?")) {
        s.setLong(1, id);
        try (var rs = s.executeQuery()) {
          assertTrue(rs.next());
          assertEquals(own.tenant, rs.getLong(1));
        }
      }
    }
  }

  @Test
  @TestSecurity(
      user = "isolation-minimum",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-minimum")})
  void anotherTenantsMinimumNeitherChangesNorGatesMine() throws SQLException {
    // The signed-in owner is the other tenant; tenant A is a fixture with its own owner.
    Fixture other = fixture("isolation-minimum");
    Fixture a = fixture("minimum-owner-" + UUID.randomUUID());
    String setMinimum =
        "{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"minOrderQuantity\":5}";

    given()
        .basePath("")
        .contentType("application/json")
        .body(setMinimum)
        .put("/api/products/" + a.product)
        .then()
        .statusCode(404);
    try (Connection c = dataSource.getConnection()) {
      assertEquals(
          0,
          ((java.math.BigDecimal)
                  TestSql.one(
                          c,
                          "SELECT min_order_quantity AS minimum FROM product WHERE id=?",
                          a.product)
                      .get("minimum"))
              .signum());
    }

    // The other tenant sets the minimum on its own product of the same name.
    given()
        .basePath("")
        .contentType("application/json")
        .body(setMinimum)
        .put("/api/products/" + other.product)
        .then()
        .statusCode(200)
        .body("minOrderQuantity", is(5));
    // It does not reach tenant A's reseller, whose product has none.
    place(a, UUID.randomUUID().toString());

    // Tenant A's own minimum still refuses A's reseller.
    long gated;
    try (Connection c = dataSource.getConnection()) {
      gated = CatalogFixtures.product(c, a.tenant, "Longganisa", "pack", "50", true, "5");
    }
    given()
        .basePath("")
        .contentType("application/json")
        .body(order(gated, 1, UUID.randomUUID().toString()))
        .post("/api/order/" + a.token + "/orders")
        .then()
        .statusCode(422)
        .body("errors", hasKey("lines[0].quantity"));
  }

  @Test
  void anotherTenantsOrdersNeverCountInMyResellersOrderedQuantity() throws SQLException {
    // Both resellers order on the same delivery date, so only the tenant could keep them apart.
    clock.pin(TestClock.manila("2026-12-02T10:00:00"));
    Fixture a = fixture("ordered-owner-a-" + UUID.randomUUID());
    Fixture b = fixture("ordered-owner-b-" + UUID.randomUUID());

    place(a, UUID.randomUUID().toString());
    given()
        .basePath("")
        .contentType("application/json")
        .body(order(b.product, 3, UUID.randomUUID().toString()))
        .post("/api/order/" + b.token + "/orders")
        .then()
        .statusCode(201);

    given()
        .basePath("")
        .get("/api/order/" + a.token)
        .then()
        .statusCode(200)
        .body("deliveryDate", is("2026-12-03"))
        .body("products.find { it.id == " + a.product + " }.orderedQuantity", is(1));
    given()
        .basePath("")
        .get("/api/order/" + b.token)
        .then()
        .statusCode(200)
        .body("products.find { it.id == " + b.product + " }.orderedQuantity", is(3))
        .body("products.id", not(hasItem((int) a.product)));
  }

  private static String window(String extra) {
    return "{\"start\":\"08:00\",\"end\":\"17:00\",\"restrictedDays\":[7]" + extra + "}";
  }

  @Test
  @TestSecurity(
      user = "isolation-window",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-window")})
  void anotherTenantsWindowNeverChangesMineAndABodyCannotNameATenant() throws SQLException {
    // The signed-in owner is the other tenant; tenant A is a fixture with its own owner.
    Fixture other = fixture("isolation-window");
    Fixture a = fixture("window-owner-" + UUID.randomUUID());

    given()
        .basePath("")
        .contentType("application/json")
        .body(window(",\"tenantId\":" + a.tenant + ",\"id\":" + a.tenant))
        .put("/api/settings/order-window")
        .then()
        .statusCode(200)
        .body("id", is((int) other.tenant))
        .body("orderWindowStart", is("08:00:00"))
        .body("restrictedDays", contains(7));
    given()
        .basePath("")
        .get("/api/settings")
        .then()
        .statusCode(200)
        .body("id", is((int) other.tenant))
        .body("orderWindowEnd", is("17:00:00"));

    // On a Sunday, which B closed, B's reseller is closed and tenant A's is not.
    clock.pin(TestClock.manila("2026-12-06T12:00:00"));
    given()
        .basePath("")
        .get("/api/order/" + other.token)
        .then()
        .statusCode(200)
        .body("orderingOpen", is(false));
    given()
        .basePath("")
        .get("/api/order/" + a.token)
        .then()
        .statusCode(200)
        .body("orderingOpen", is(true))
        .body("opensAt", nullValue())
        .body("closesAt", nullValue());

    try (Connection c = dataSource.getConnection()) {
      var untouched =
          TestSql.one(
              c,
              "SELECT order_window_start AS s, order_window_end AS e,"
                  + " cardinality(restricted_days) AS days FROM business WHERE id=?",
              a.tenant);
      assertNull(untouched.get("s"));
      assertNull(untouched.get("e"));
      assertEquals(0, untouched.get("days"));
    }
  }

  @Test
  @TestSecurity(
      user = "isolation-window-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-window-nobody")})
  void anOwnerWithNoBusinessCannotSaveAWindow() {
    given()
        .basePath("")
        .contentType("application/json")
        .body(window(""))
        .put("/api/settings/order-window")
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
  }

  @Test
  @TestSecurity(
      user = "isolation-quote-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-quote-nobody")})
  void anOwnerWithNoBusinessCannotCreateAQuote() {
    given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"resellerId\":1,\"lines\":[{\"sellingUnitId\":1,\"quantity\":1}],"
                + "\"expiresOn\":\"2027-01-15\"}")
        .post("/api/quotes")
        .then()
        .statusCode(404)
        .contentType("application/problem+json")
        .body("detail", is("Not found"));
  }

  @Test
  @TestSecurity(
      user = "isolation-quote-user-only",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-quote-user-only")})
  void aKnownUserWithNoBusinessCannotCreateAQuote() {
    // The first call to /me records the user and its identity, so the subject is known.
    given().basePath("").get("/api/me").then().statusCode(200).body("business", nullValue());

    given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"resellerId\":1,\"lines\":[{\"sellingUnitId\":1,\"quantity\":1}],"
                + "\"expiresOn\":\"2027-01-15\"}")
        .post("/api/quotes")
        .then()
        .statusCode(404)
        .contentType("application/problem+json")
        .body("detail", is("Not found"));
  }

  @Test
  void savingAWindowWithoutACredentialIsUnauthorized() {
    given()
        .basePath("")
        .contentType("application/json")
        .body(window(""))
        .put("/api/settings/order-window")
        .then()
        .statusCode(401);
  }

  @Test
  void settingAMinimumWithoutACredentialIsUnauthorized() {
    String body = "{\"name\":\"Hamonado\",\"unitId\":1,\"price\":120,\"minOrderQuantity\":5}";
    given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/products")
        .then()
        .statusCode(401);
    given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .put("/api/products/1")
        .then()
        .statusCode(401);
  }

  private long business(String subject) throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  private long product(long tenant, String name, boolean active) throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      return CatalogFixtures.product(c, tenant, name, "pack", "10", active, "0");
    }
  }

  /** What a cursor of the product list is: its tag and the key of the last row, nothing else. */
  private static String productCursor(boolean active, long id) {
    return java.util.Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(
            ("[\"p\"," + active + "," + id + "]").getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  @Test
  @TestSecurity(
      user = "isolation-product-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-product-pages")})
  void aProductPageAndAnyCursorStayInsideTheCallersOwnProducts() throws SQLException {
    long mine = business("isolation-product-pages");
    long theirs = business("pages-foreign-" + UUID.randomUUID());
    // Creation order puts the caller's rows on each side of the other tenant's.
    long before = product(mine, "Mine before", true);
    long sleepyBefore = product(mine, "Mine before, inactive", false);
    long a1 = product(theirs, "Theirs one", true);
    long a2 = product(theirs, "Theirs two", true);
    product(theirs, "Theirs asleep", false);
    long after = product(mine, "Mine after", true);
    long sleepyAfter = product(mine, "Mine after, inactive", false);

    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) before, (int) after, (int) sleepyBefore, (int) sleepyAfter))
        .body("nextCursor", nullValue());

    // The cursor tenant A's owner gets for limit=1 is the tag and the key of A's first row, so
    // this is the one A's owner would hand over. B reads only B's own rows after that position.
    given()
        .basePath("")
        .queryParam("after", productCursor(true, a1))
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) after, (int) sleepyBefore, (int) sleepyAfter))
        .body("nextCursor", nullValue());
    given()
        .basePath("")
        .queryParam("after", productCursor(true, a2))
        .queryParam("limit", 1)
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) after))
        .body("nextCursor", notNullValue());
    given()
        .basePath("")
        .queryParam("after", productCursor(false, a1))
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) sleepyAfter));
    // A position that no row has is only a position.
    given()
        .basePath("")
        .queryParam("after", productCursor(true, Long.MAX_VALUE))
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) sleepyBefore, (int) sleepyAfter));
  }

  @Test
  void listingProductsWithoutACredentialIsUnauthorizedWhateverIsAsked() {
    for (String query : new String[] {"", "?limit=1", "?limit=abc&after=!!!", "?q=toc&limit=0"})
      given().basePath("").get("/api/products" + query).then().statusCode(401);
  }

  @Test
  @TestSecurity(
      user = "isolation-product-search",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-product-search")})
  void aProductSearchNeverFindsAnotherTenantsProductNames() throws SQLException {
    long mine = business("isolation-product-search");
    long theirs = business("search-foreign-" + UUID.randomUUID());
    long own = product(mine, "Shared tocino", true);
    product(theirs, "Shared tocino", true);
    product(theirs, "Secret longganisa", true);
    product(theirs, "Secret ham", false);

    given()
        .basePath("")
        .queryParam("q", "secret")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items", empty())
        .body("nextCursor", nullValue());
    given()
        .basePath("")
        .queryParam("q", "tocino")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) own))
        .body("nextCursor", nullValue());
    // A search for everything the other tenant has, one row at a time, still gives only mine.
    given()
        .basePath("")
        .queryParam("q", "s")
        .queryParam("limit", 1)
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) own))
        .body("nextCursor", nullValue());
  }

  private long reseller(long tenant, String name, String mobile, String token)
      throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      return insert(
          c,
          "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
              + TestSql.firstBranch(tenant)
              + ",?,?,?) RETURNING id",
          tenant,
          name,
          mobile,
          token);
    }
  }

  private static String resellerCursor(String lowerName, long id) {
    return java.util.Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(
            ("[\"r\",\"" + lowerName + "\"," + id + "]")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  @Test
  @TestSecurity(
      user = "isolation-reseller-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-reseller-pages")})
  void aResellerPageAndAnyCursorStayInsideTheCallersOwnResellers() throws SQLException {
    long mine = business("isolation-reseller-pages");
    long theirs = business("reseller-pages-foreign-" + UUID.randomUUID());
    String secretToken = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    long alma = reseller(mine, "Alma", "+639170000001", UUID.randomUUID().toString().substring(0, 22));
    long a1 = reseller(theirs, "Theirs Maria", "+639179990001", secretToken);
    reseller(theirs, "Theirs Zora", "+639179990002", UUID.randomUUID().toString().substring(0, 22));
    long zeny = reseller(mine, "Zeny", "+639170000002", UUID.randomUUID().toString().substring(0, 22));

    String own =
        given()
            .basePath("")
            .get("/api/resellers")
            .then()
            .statusCode(200)
            .body("items.id", contains((int) alma, (int) zeny))
            .body("nextCursor", nullValue())
            .extract()
            .asString();
    // Nothing of the other tenant's reaches the answer, not its names, mobiles, tokens or links.
    for (String theirsOnly : new String[] {"Theirs", "639179990", secretToken})
      assertFalse(own.contains(theirsOnly), theirsOnly);

    // A cursor made from the other tenant's reseller: B reads its own rows after that position.
    String afterMaria =
        given()
            .basePath("")
            .queryParam("after", resellerCursor("theirs maria", a1))
            .get("/api/resellers")
            .then()
            .statusCode(200)
            .body("items.id", contains((int) zeny))
            .body("nextCursor", nullValue())
            .extract()
            .asString();
    assertFalse(afterMaria.contains("Theirs"));
    assertFalse(afterMaria.contains(secretToken));
    // The same name and a later id, then an earlier one: only the position counts.
    given()
        .basePath("")
        .queryParam("after", resellerCursor("alma", alma))
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) zeny));
    given()
        .basePath("")
        .queryParam("after", resellerCursor("alma", alma - 1))
        .queryParam("limit", 1)
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) alma))
        .body("nextCursor", notNullValue());
    // Past the end in any collation: the caller's own last name with the largest id. A character
    // such as y-diaeresis sorts after "zeny" only in a C-like collation, so none is used here.
    given()
        .basePath("")
        .queryParam("after", resellerCursor("zeny", Long.MAX_VALUE))
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .body("items", empty());
  }

  @Test
  void aLinkTokenIsNotAnOwnerCredentialOnTheListsAndTheLinkIgnoresPagingParameters()
      throws SQLException {
    Fixture f = fixture("link-bearer-" + UUID.randomUUID());
    product(f.tenant, "Tocino", true);
    product(f.tenant, "Sleeping", false);
    for (String path : new String[] {"/api/products", "/api/resellers", "/api/orders"})
      for (String query : new String[] {"", "?limit=1", "?q=rosa"})
        given()
            .basePath("")
            .header("Authorization", "Bearer " + f.token)
            .get(path + query)
            .then()
            .statusCode(401);

    // The reseller's price list is one form of every active product, whatever it is asked for.
    given()
        .basePath("")
        .queryParam("limit", 1)
        .queryParam("q", "x")
        .queryParam("after", "!!!")
        .get("/api/order/" + f.token)
        .then()
        .statusCode(200)
        .body("products.name", containsInAnyOrder("Hamonado", "Tocino"));
  }

  @Test
  @TestSecurity(
      user = "isolation-reseller-search",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-reseller-search")})
  void aResellerSearchNeverFindsAnotherTenantsNamesMobilesOrTokens() throws SQLException {
    long mine = business("isolation-reseller-search");
    long theirs = business("reseller-search-foreign-" + UUID.randomUUID());
    String secretToken = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    long own = reseller(mine, "Shared Rosa", "+639170000001", UUID.randomUUID().toString().substring(0, 22));
    reseller(theirs, "Shared Rosa", "+639179990001", secretToken);
    reseller(theirs, "Secret Mila", "+639179990002", UUID.randomUUID().toString().substring(0, 22));

    for (String q : new String[] {"secret", "mila", "639179990", "9990001", secretToken})
      given()
          .basePath("")
          .queryParam("q", q)
          .get("/api/resellers")
          .then()
          .statusCode(200)
          .body("items", empty())
          .body("nextCursor", nullValue());
    String shared =
        given()
            .basePath("")
            .queryParam("q", "shared")
            .get("/api/resellers")
            .then()
            .statusCode(200)
            .body("items.id", contains((int) own))
            .body("nextCursor", nullValue())
            .extract()
            .asString();
    assertFalse(shared.contains("639179990"));
    assertFalse(shared.contains(secretToken));
    // A search for a letter both have, one row at a time, still ends with the caller's row.
    given()
        .basePath("")
        .queryParam("q", "e")
        .queryParam("limit", 1)
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) own))
        .body("nextCursor", nullValue());
  }

  /** What a cursor of the order list is: its tag, a status and a number, nothing else. */
  private static String orderCursor(String status, long number) {
    return java.util.Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(
            ("[\"o\",\"" + status + "\"," + number + "]")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  @Test
  @TestSecurity(
      user = "isolation-order-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-order-pages")})
  void anOrderPageAndAnyCursorStayInsideTheCallersOwnOrders() throws SQLException {
    long mine = business("isolation-order-pages");
    long theirs = business("order-pages-foreign-" + UUID.randomUUID());
    var day = java.time.LocalDate.of(2026, 12, 4);
    try (Connection c = dataSource.getConnection()) {
      // Numbers are a business's own, so the two businesses use the same ones and others.
      long myProduct = ListFixtures.product(c, mine, "Mine");
      long theirProduct = ListFixtures.product(c, theirs, "Theirs");
      long myReseller = ListFixtures.reseller(c, mine, "Rosa").id();
      long theirReseller = ListFixtures.reseller(c, theirs, "Secret Rosa").id();
      ListFixtures.order(c, mine, myReseller, myProduct, 90, "placed", day);
      ListFixtures.order(c, theirs, theirReseller, theirProduct, 52, "placed", day);
      ListFixtures.order(c, theirs, theirReseller, theirProduct, 51, "placed", day);
      ListFixtures.order(c, mine, myReseller, myProduct, 10, "placed", day);
      ListFixtures.order(c, theirs, theirReseller, theirProduct, 60, "confirmed", day);
      ListFixtures.order(c, mine, myReseller, myProduct, 70, "confirmed", day);
      ListFixtures.order(c, theirs, theirReseller, theirProduct, 5, "cancelled", day);
    }

    String all =
        given()
            .basePath("")
            .get("/api/orders")
            .then()
            .statusCode(200)
            .body("items.number", contains(90, 10, 70))
            .body("nextCursor", nullValue())
            .extract()
            .asString();
    assertFalse(all.contains("Secret"));
    given()
        .basePath("")
        .queryParam("date", day.toString())
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.number", contains(90, 10, 70));

    // The cursor tenant A's owner gets is the tag, the status and the number of A's last row, so
    // this is what they would hand over. B reads only B's own rows after that position.
    given()
        .basePath("")
        .queryParam("after", orderCursor("placed", 51))
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.number", contains(10, 70))
        .body("nextCursor", nullValue());
    given()
        .basePath("")
        .queryParam("after", orderCursor("placed", 52))
        .queryParam("limit", 1)
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.number", contains(10))
        .body("nextCursor", notNullValue());
    given()
        .basePath("")
        .queryParam("after", orderCursor("confirmed", 60))
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.number", empty());
    // A position that no row has is only a position.
    given()
        .basePath("")
        .queryParam("after", orderCursor("placed", Long.MAX_VALUE))
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.number", contains(90, 10, 70));
    given()
        .basePath("")
        .queryParam("after", orderCursor("cancelled", 5))
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items", empty());
  }

  @Test
  void listingOrdersWithoutACredentialIsUnauthorizedWhateverIsAsked() {
    for (String query :
        new String[] {"", "?limit=1", "?limit=abc&after=!!!", "?date=2026-12-04&status=placed&q=1"})
      given().basePath("").get("/api/orders" + query).then().statusCode(401);
  }

  @Test
  @TestSecurity(
      user = "isolation-order-search",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-order-search")})
  void anOrderSearchNeverFindsAnotherTenantsResellerNamesOrOrderNumbers() throws SQLException {
    long mine = business("isolation-order-search");
    long theirs = business("order-search-foreign-" + UUID.randomUUID());
    var day = java.time.LocalDate.of(2026, 12, 4);
    long own;
    try (Connection c = dataSource.getConnection()) {
      long myProduct = ListFixtures.product(c, mine, "Mine");
      long theirProduct = ListFixtures.product(c, theirs, "Theirs");
      long myReseller = ListFixtures.reseller(c, mine, "Shared Rosa").id();
      long theirShared = ListFixtures.reseller(c, theirs, "Shared Rosa").id();
      long theirSecret = ListFixtures.reseller(c, theirs, "Secret Mila").id();
      own = ListFixtures.order(c, mine, myReseller, myProduct, 5, "placed", day);
      ListFixtures.order(c, theirs, theirShared, theirProduct, 5, "placed", day);
      ListFixtures.order(c, theirs, theirSecret, theirProduct, 777, "placed", day);
      ListFixtures.order(c, theirs, theirSecret, theirProduct, 778, "confirmed", day);
    }

    for (String q : new String[] {"secret", "mila", "777", "#777", "#778"})
      given()
          .basePath("")
          .queryParam("q", q)
          .get("/api/orders")
          .then()
          .statusCode(200)
          .body("items", empty())
          .body("nextCursor", nullValue());
    // A name and a number both businesses have finds the caller's own order once.
    for (String q : new String[] {"shared", "5", "#5"})
      given()
          .basePath("")
          .queryParam("q", q)
          .get("/api/orders")
          .then()
          .statusCode(200)
          .body("items.id", contains((int) own))
          .body("items.resellerName", contains("Shared Rosa"))
          .body("nextCursor", nullValue());
    // A search broad enough for everything the other tenant has, one row at a time.
    given()
        .basePath("")
        .queryParam("q", "s")
        .queryParam("limit", 1)
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) own))
        .body("nextCursor", nullValue());
  }

  @Test
  @TestSecurity(
      user = "isolation-order-counts",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "isolation-order-counts")})
  void anotherTenantsOrdersNeverCountInMyCountsOrMyEarliestOpenDate() throws SQLException {
    long mine = business("isolation-order-counts");
    long theirs = business("counts-foreign-" + UUID.randomUUID());
    var day = java.time.LocalDate.of(2026, 12, 4);
    var later = day.plusDays(3);
    try (Connection c = dataSource.getConnection()) {
      long theirProduct = ListFixtures.product(c, theirs, "Theirs");
      long theirReseller = ListFixtures.reseller(c, theirs, "Secret Rosa").id();
      ListFixtures.order(c, theirs, theirReseller, theirProduct, 1, "placed", day, "500.00");
      ListFixtures.order(c, theirs, theirReseller, theirProduct, 2, "confirmed", day, "700.00");
      ListFixtures.order(c, theirs, theirReseller, theirProduct, 3, "delivered", day, "900.00");
    }

    // The caller has no orders yet: every count is zero and there is no open date.
    for (String query : new String[] {"", "?date=" + day}) {
      var counts =
          given()
              .basePath("")
              .get("/api/orders/counts" + query)
              .then()
              .statusCode(200)
              .body("earliestOpenDeliveryDate", nullValue());
      for (String status : new String[] {"placed", "confirmed", "delivered", "cancelled"})
        counts.body(status + ".count", is(0)).body(status + ".total", is(0.0f));
      assertFalse(counts.extract().asString().contains("Secret"));
    }

    // One order of the caller's own, on a later date, is all the counts show.
    try (Connection c = dataSource.getConnection()) {
      long myProduct = ListFixtures.product(c, mine, "Mine");
      long myReseller = ListFixtures.reseller(c, mine, "Rosa").id();
      ListFixtures.order(c, mine, myReseller, myProduct, 1, "placed", later, "40.00");
    }
    given()
        .basePath("")
        .get("/api/orders/counts")
        .then()
        .statusCode(200)
        .body("placed.count", is(1))
        .body("placed.total", is(40.0f))
        .body("confirmed.count", is(0))
        .body("delivered.count", is(0))
        .body("earliestOpenDeliveryDate", is(later.toString()));
    given()
        .basePath("")
        .queryParam("date", day.toString())
        .get("/api/orders/counts")
        .then()
        .statusCode(200)
        .body("placed.count", is(0))
        .body("earliestOpenDeliveryDate", nullValue());
  }

  @Test
  void countingOrdersWithoutACredentialOrWithALinkTokenIsUnauthorized() throws SQLException {
    Fixture f = fixture("counts-link-" + UUID.randomUUID());
    for (String query : new String[] {"", "?date=2026-12-04", "?date=tomorrow"}) {
      given().basePath("").get("/api/orders/counts" + query).then().statusCode(401);
      given()
          .basePath("")
          .header("Authorization", "Bearer " + f.token)
          .get("/api/orders/counts" + query)
          .then()
          .statusCode(401);
    }
  }

  /** A staff member of A with something of A's, and a business B with one of everything. */
  record Pair(
      DiscrepancyFixtures.Shop a,
      long aOrder,
      DiscrepancyFixtures.Shop b,
      long bPlaced,
      long bDelivered,
      long bQuote) {}

  private Pair pair(String aOwner, String aStaff, String bOwner) throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      var a = DiscrepancyFixtures.shop(c, aOwner);
      TestOwners.addStaff(c, a.tenant(), aStaff);
      long aOrder =
          DiscrepancyFixtures.order(c, a, a.rosa(), "confirmed", DiscrepancyFixtures.ham(a, "3"))
              .id();
      var b = DiscrepancyFixtures.shop(c, bOwner);
      long bPlaced =
          DiscrepancyFixtures.order(c, b, b.rosa(), "placed", DiscrepancyFixtures.ham(b, "100"))
              .id();
      var delivered =
          DiscrepancyFixtures.delivered(c, b, b.rosa(), DiscrepancyFixtures.ham(b, "10"));
      DiscrepancyFixtures.report(c, b, delivered, "reseller");
      long quote =
          QuoteIsolationTest.sentQuote(
              c,
              new QuoteIsolationTest.Tenant(
                  b.tenant(), b.ham(), b.rosa(), b.rosaToken(), b.ben(), b.benToken()),
              1);
      return new Pair(a, aOrder, b, bPlaced, delivered.id(), quote);
    }
  }

  private static String notFoundOrNot(String verb, String path, String body) {
    var request = given().basePath("").contentType("application/json");
    var response = (body == null ? request : request.body(body)).request(verb, path);
    return response.statusCode() == 404 && "Not found".equals(response.jsonPath().getString("detail"))
        ? ""
        : verb + " " + path + " -> " + response.statusCode();
  }

  @Test
  @TestSecurity(
      user = "iso-staff-a",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-staff-a")})
  void aStaffMemberOfOneBusinessFindsNothingOfAnother() throws SQLException {
    Pair p = pair("iso-staff-a-owner", "iso-staff-a", "iso-staff-b-owner");
    given().basePath("").get("/api/orders/" + p.aOrder).then().statusCode(200);

    String filing = DiscrepancyFixtures.body(DiscrepancyFixtures.line(p.b.ham(), "8"));
    java.util.List<String> found = new java.util.ArrayList<>();
    for (String[] call :
        new String[][] {
          {"GET", "/api/orders/" + p.bPlaced, null},
          {"POST", "/api/orders/" + p.bPlaced + "/confirm", null},
          {"POST", "/api/orders/" + p.bPlaced + "/cancel", null},
          {"POST", "/api/orders/" + p.bPlaced + "/deliver", "{\"paid\":true}"},
          {"POST", "/api/orders/" + p.bPlaced + "/mark-paid", null},
          {"POST", "/api/orders/" + p.bPlaced + "/online-payment/check", null},
          {"GET", "/api/orders/" + p.bDelivered + "/discrepancy", null},
          {"POST", "/api/orders/" + p.bDelivered + "/discrepancy", filing},
          {"POST", "/api/orders/" + p.bDelivered + "/discrepancy/approve", "{}"},
          {"POST", "/api/orders/" + p.bDelivered + "/discrepancy/decline", "{}"},
          {"GET", "/api/quotes/" + p.bQuote, null},
          {"POST", "/api/quotes/" + p.bQuote + "/send", null},
          {"POST", "/api/quotes/" + p.bQuote + "/cancel", null},
          {"POST", "/api/resellers/" + p.b.rosa() + "/reissue-link", null}
        }) {
      String wrong = notFoundOrNot(call[0], call[1], call[2]);
      if (!wrong.isEmpty()) found.add(wrong);
    }
    assertEquals(java.util.List.of(), found);

    given().basePath("").get("/api/orders").then().statusCode(200)
        .body("items.id", contains((int) p.aOrder));
    given().basePath("").get("/api/orders/counts").then().statusCode(200)
        .body("confirmed.count", is(1))
        .body("placed.count", is(0))
        .body("delivered.count", is(0));
    given().basePath("").get("/api/products").then().statusCode(200)
        .body("items.id", not(hasItem((int) p.b.ham())));
    given().basePath("").get("/api/resellers").then().statusCode(200)
        .body("items.id", not(hasItem((int) p.b.rosa())));
    given().basePath("").get("/api/quotes").then().statusCode(200).body("items", hasSize(0));
    given().basePath("").get("/api/quotes/counts").then().statusCode(200).body("sent", is(0));
    given().basePath("").get("/api/discrepancies").then().statusCode(200).body("$", hasSize(0));
    given()
        .basePath("")
        .get("/api/production-run?date=" + java.time.LocalDate.now())
        .then()
        .statusCode(200)
        .body("lines[0].quantity", is(3))
        .body("unconfirmedCount", is(0));
  }

  @Test
  @TestSecurity(
      user = "iso-staff-owner-only",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-staff-owner-only")})
  void aStaffMembersOwnerOnlyRefusalIsTheSameForAnotherBusinessesIds() throws SQLException {
    Pair p = pair("iso-staff-owner-only-owner", "iso-staff-owner-only", "iso-staff-owner-only-b");
    var own = refusals(p.a.rosa(), p.a.ham());
    var foreign = refusals(p.b.rosa(), p.b.ham());
    var unknown = refusals(Long.MAX_VALUE, Long.MAX_VALUE);
    assertEquals(4, own.size());
    assertEquals(own, foreign);
    assertEquals(own, unknown);
    for (String refusal : own) assertEquals("Only the owner can do this", refusal);
  }

  /** The detail of the answer to four owner-only calls naming these ids, which must all be 403. */
  private static java.util.List<String> refusals(long reseller, long product) {
    String json = "application/json";
    var responses =
        java.util.List.of(
            given().basePath("").contentType(json).body("{\"name\":\"X\",\"mobile\":\"+639170000001\"}")
                .put("/api/resellers/" + reseller),
            given().basePath("").post("/api/resellers/" + reseller + "/block"),
            given().basePath("").contentType(json).body("{\"name\":\"X\",\"unitId\":1}")
                .put("/api/products/" + product),
            given().basePath("").contentType(json).body("{\"priceTierId\":null}")
                .put("/api/resellers/" + reseller + "/price-tier"));
    for (var response : responses) response.then().statusCode(403);
    return responses.stream().map(r -> r.jsonPath().getString("detail")).toList();
  }

  private long invitationOf(long tenant, String email) throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      return InvitationFixtures.inviteForAWeek(c, tenant, email);
    }
  }

  private long invitationRowsOf(long tenant) throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      return InvitationFixtures.invitations(c, tenant);
    }
  }

  @Test
  @TestSecurity(
      user = "iso-invitations-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-invitations-b")})
  void anotherBusinessOwnerSeesAndCancelsNoneOfAnothersInvitations() throws SQLException {
    long a;
    long b;
    try (Connection c = dataSource.getConnection()) {
      a = TestOwners.createBusiness(c, "iso-invitations-a");
      b = TestOwners.createBusiness(c, "iso-invitations-b");
    }
    long shared = invitationOf(a, "shared.address@gmail.com");
    long aOnly = invitationOf(a, "a.only@gmail.com");

    given()
        .basePath("")
        .get("/api/staff")
        .then()
        .statusCode(200)
        .body("staff", hasSize(0))
        .body("invitations", hasSize(0));
    String known = null;
    String unknown = null;
    for (long id : new long[] {shared, aOnly, Long.MAX_VALUE}) {
      var response = given().basePath("").delete("/api/staff/invitations/" + id);
      response.then().statusCode(404).body("detail", is("Not found"));
      if (id == shared) known = response.asString();
      if (id == Long.MAX_VALUE) unknown = response.asString();
    }
    assertEquals(unknown, known);
    assertEquals(2, invitationRowsOf(a));

    // B inviting an address A invited is B's own invitation: a new row, not A's renewed.
    long mine =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"email\":\"shared.address@gmail.com\"}")
            .post("/api/staff/invitations")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    assertNotEquals(shared, mine);
    assertEquals(2, invitationRowsOf(a));
    assertEquals(1, invitationRowsOf(b));
    given()
        .basePath("")
        .get("/api/staff")
        .then()
        .body("invitations", hasSize(1))
        .body("invitations[0].id", is((int) mine));
  }

  private long staffRowsOf(long tenant) throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      return ((Number)
              TestSql.one(c, "SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant)
                  .get("n"))
          .longValue();
    }
  }

  @Test
  @TestSecurity(
      user = "iso-staff-remove-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-staff-remove-b")})
  void anotherBusinessOwnerSeesAndRemovesNoneOfAnothersStaff() throws SQLException {
    long a;
    long b;
    long aStaffRow;
    try (Connection c = dataSource.getConnection()) {
      a = TestOwners.createBusiness(c, "iso-staff-remove-a");
      b = TestOwners.createBusiness(c, "iso-staff-remove-b");
      long member = TestOwners.addStaff(c, a, "iso-staff-remove-a-member");
      aStaffRow =
          TestSql.id(
              TestSql.one(
                  c, "SELECT id FROM staff_member WHERE tenant_id = ? AND user_id = ?", a, member));
    }

    given()
        .basePath("")
        .get("/api/staff")
        .then()
        .statusCode(200)
        .body("staff", hasSize(0))
        .body("invitations", hasSize(0));
    String known = null;
    String unknown = null;
    for (long id : new long[] {aStaffRow, Long.MAX_VALUE}) {
      var response = given().basePath("").delete("/api/staff/" + id);
      response.then().statusCode(404).body("detail", is("Not found"));
      if (id == aStaffRow) known = response.asString();
      else unknown = response.asString();
    }
    assertEquals(unknown, known);
    assertEquals(1, staffRowsOf(a));
  }

  @Test
  @TestSecurity(
      user = "iso-join-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-join-b")})
  void joiningOneBusinessesInvitationLeavesAnotherBusinessesInvitationOfTheAddressUnclaimed()
      throws SQLException {
    long a;
    long b;
    try (Connection c = dataSource.getConnection()) {
      a = TestOwners.createBusiness(c, "iso-join-a");
      b = TestOwners.createBusiness(c, "iso-join-b");
    }
    long theirs = invitationOf(a, "both.invited@gmail.com");
    long mine =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"email\":\"both.invited@gmail.com\"}")
            .post("/api/staff/invitations")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    assertNotEquals(theirs, mine);

    invitations.accept(
        "iso-join-person",
        new Requests.TokenEmail("both.invited@gmail.com", Boolean.TRUE, null),
        mine);

    assertEquals(1, staffRowsOf(b));
    assertEquals(0, staffRowsOf(a));
    assertEquals(0, invitationRowsOf(b));
    assertEquals(1, invitationRowsOf(a));
  }

  @Test
  void aLinkTokenAsTheBearerIsUnauthorizedOnTheSixStaffAndInvitationOperations()
      throws SQLException {
    Fixture f = fixture("staff-link-" + UUID.randomUUID());
    String json = "application/json";
    for (String[] call :
        new String[][] {
          {"GET", "/api/staff", null},
          {"POST", "/api/staff/invitations", "{\"email\":\"link.token@gmail.com\"}"},
          {"DELETE", "/api/staff/invitations/1", null},
          {"DELETE", "/api/staff/1", null},
          {"GET", "/api/invitations", null},
          {"POST", "/api/invitations/1/accept", null}
        }) {
      var request = given().basePath("").contentType(json).header("Authorization", "Bearer " + f.token);
      int status = (call[2] == null ? request : request.body(call[2])).request(call[0], call[1]).statusCode();
      assertEquals(401, status, call[0] + " " + call[1]);
    }
  }

  @Test
  @TestSecurity(
      user = "iso-staff-ops-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-staff-ops-nobody")})
  void aSignedInUserWithNoBusinessIsNotFoundOnTheFourStaffOperationsAndSeesNoInvitations() {
    String json = "application/json";
    for (String[] call :
        new String[][] {
          {"GET", "/api/staff", null},
          {"POST", "/api/staff/invitations", "{\"email\":\"nobody.invites@gmail.com\"}"},
          {"DELETE", "/api/staff/invitations/1", null},
          {"DELETE", "/api/staff/1", null}
        }) {
      var request = given().basePath("").contentType(json);
      var response = (call[2] == null ? request : request.body(call[2])).request(call[0], call[1]);
      response.then().statusCode(404).body("detail", is("Not found"));
    }
    given().basePath("").get("/api/invitations").then().statusCode(200).body("$", hasSize(0));
  }

  /** An entry written straight into a business's log by its owner; its id. */
  private long auditEntry(Connection c, long tenant) throws SQLException {
    return AuditLogApiTest.entry(c, tenant, AuditRows.owner(c, tenant), "settings_changed", null, null);
  }

  private long auditEntries(long tenant) throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      return AuditRows.entries(c, tenant).size();
    }
  }

  private static String auditCursor(long id) {
    return java.util.Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(("[\"a\"," + id + "]").getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  @Test
  @TestSecurity(
      user = "iso-audit-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-audit-b")})
  void anotherBusinessOwnerSeesNoneOfAnothersAuditLogAndWritesNothingToIt() throws SQLException {
    long bOlder;
    long aEntry;
    long bNewer;
    DiscrepancyFixtures.Shop a;
    long aTier;
    long aQuote;
    long aInvitation;
    long aStaff;
    long b;
    try (Connection c = dataSource.getConnection()) {
      b = DiscrepancyFixtures.shop(c, "iso-audit-b").tenant();
      a = DiscrepancyFixtures.shop(c, "iso-audit-a-" + UUID.randomUUID());
      bOlder = auditEntry(c, b);
      auditEntry(c, a.tenant());
      aEntry = auditEntry(c, a.tenant());
      auditEntry(c, a.tenant());
      bNewer = auditEntry(c, b);
      aTier =
          insert(
              c,
              "INSERT INTO price_tier(tenant_id,name) VALUES (?,'Gold') RETURNING id",
              a.tenant());
      aQuote =
          QuoteIsolationTest.sentQuote(
              c,
              new QuoteIsolationTest.Tenant(
                  a.tenant(), a.ham(), a.rosa(), a.rosaToken(), a.ben(), a.benToken()),
              1);
      aInvitation = InvitationFixtures.inviteForAWeek(c, a.tenant(), "iso.audit.a@gmail.com");
      aStaff = TestOwners.addStaff(c, a.tenant(), "iso-audit-a-staff-" + UUID.randomUUID());
    }

    given()
        .basePath("")
        .get("/api/audit-log")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) bNewer, (int) bOlder))
        .body("nextCursor", nullValue());
    given()
        .basePath("")
        .queryParam("after", auditCursor(aEntry))
        .get("/api/audit-log")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) bOlder))
        .body("nextCursor", nullValue());

    long aBefore = auditEntries(a.tenant());
    long bBefore = auditEntries(b);
    String json = "application/json";
    java.util.List<String> found = new java.util.ArrayList<>();
    for (String[] call :
        new String[][] {
          {"PUT", "/api/products/" + a.ham(), "{\"name\":\"X\"," + inUnit("pack") + "}"},
          {"PUT", basePath(a.ham()) + "/tier-prices/" + aTier, "{\"price\":1}"},
          {"DELETE", basePath(a.ham()) + "/tier-prices/" + aTier, null},
          {"PUT", "/api/price-tiers/" + aTier, "{\"name\":\"X\",\"active\":true}"},
          {"PUT", "/api/resellers/" + a.rosa(), "{\"name\":\"X\",\"mobile\":\"+639170000001\"}"},
          {"PUT", "/api/resellers/" + a.rosa() + "/price-tier", "{\"priceTierId\":null}"},
          {"POST", "/api/resellers/" + a.rosa() + "/block", null},
          {"POST", "/api/resellers/" + a.rosa() + "/unblock", null},
          {"POST", "/api/resellers/" + a.rosa() + "/reissue-link", null},
          {"POST", "/api/quotes/" + aQuote + "/send", null},
          {"POST", "/api/quotes/" + aQuote + "/cancel", null},
          {"DELETE", "/api/staff/invitations/" + aInvitation, null},
          {"DELETE", "/api/staff/" + aStaff, null}
        }) {
      String wrong = notFoundOrNot(call[0], call[1], call[2]);
      if (!wrong.isEmpty()) found.add(wrong);
    }
    assertEquals(java.util.List.of(), found);
    assertEquals(aBefore, auditEntries(a.tenant()));
    assertEquals(bBefore, auditEntries(b));
  }

  @Test
  @TestSecurity(
      user = "iso-audit-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-audit-staff")})
  void aStaffMemberGetsTheSameOwnerOnlyRefusalWithAndWithoutParameters() throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "iso-audit-staff-owner-" + UUID.randomUUID());
      TestOwners.addStaff(c, tenant, "iso-audit-staff");
      auditEntry(c, tenant);
    }
    assertOwnerOnlyRefusalWithAndWithoutParameters();
  }

  @Test
  @TestSecurity(
      user = "iso-audit-staff-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-audit-staff-b")})
  void aSecondBusinessesStaffMemberGetsTheSameOwnerOnlyRefusal() throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      long a = TestOwners.createBusiness(c, "iso-audit-staff-a-owner-" + UUID.randomUUID());
      TestOwners.addStaff(c, a, "iso-audit-staff-a-" + UUID.randomUUID());
      auditEntry(c, a);
      long b = TestOwners.createBusiness(c, "iso-audit-staff-b-owner-" + UUID.randomUUID());
      TestOwners.addStaff(c, b, "iso-audit-staff-b");
      auditEntry(c, b);
      auditEntry(c, b);
    }
    assertOwnerOnlyRefusalWithAndWithoutParameters();
  }

  /**
   * The owner-only refusal, the same for every staff member of every business: the whole problem,
   * with nothing of the caller's business, and the same body with any parameters.
   */
  private static void assertOwnerOnlyRefusalWithAndWithoutParameters() {
    var bare = given().basePath("").get("/api/audit-log");
    var asked =
        given()
            .basePath("")
            .queryParam("limit", "0")
            .queryParam("after", "x")
            .queryParam("area", "nope")
            .get("/api/audit-log");
    bare.then().statusCode(403).body("detail", is("Only the owner can do this"));
    asked.then().statusCode(403);
    assertEquals(
        java.util.Map.of(
            "type", "about:blank",
            "title", "Forbidden",
            "status", 403,
            "detail", "Only the owner can do this",
            "errors", java.util.Map.of()),
        bare.jsonPath().getMap(""));
    assertEquals(bare.asString(), asked.asString());
  }

  @Test
  @TestSecurity(
      user = "iso-audit-removed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-audit-removed")})
  void aRemovedStaffMemberFindsNoAuditLog() throws SQLException {
    try (Connection c = dataSource.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "iso-audit-removed-owner-" + UUID.randomUUID());
      long user = TestOwners.addStaff(c, tenant, "iso-audit-removed");
      auditEntry(c, tenant);
      TestSql.execute(c, "DELETE FROM staff_member WHERE user_id = ?", user);
    }
    given()
        .basePath("")
        .get("/api/audit-log")
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
  }

  @Test
  @TestSecurity(
      user = "iso-audit-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-audit-nobody")})
  void aSignedInUserWithNoBusinessFindsNoAuditLog() {
    given()
        .basePath("")
        .get("/api/audit-log")
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
  }

  @Test
  void theAuditLogRefusesNoCredentialAndALinkTokenAndIsNotUnderTheLink() throws SQLException {
    Fixture f = fixture("audit-link-" + UUID.randomUUID());
    given().basePath("").get("/api/audit-log").then().statusCode(401);
    given()
        .basePath("")
        .header("Authorization", "Bearer " + f.token)
        .get("/api/audit-log")
        .then()
        .statusCode(401);
    given().basePath("").get("/api/order/" + f.token + "/audit-log").then().statusCode(404);
  }

  @Test
  @TestSecurity(
      user = "iso-audit-areas-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-audit-areas-b")})
  void eachAreaOfOneBusinessesLogHoldsOnlyItsOwnEntriesOfThatArea() throws SQLException {
    java.util.Map<String, Long> mine = new java.util.HashMap<>();
    try (Connection c = dataSource.getConnection()) {
      var b = DiscrepancyFixtures.shop(c, "iso-audit-areas-b");
      var a = DiscrepancyFixtures.shop(c, "iso-audit-areas-a-" + UUID.randomUUID());
      long bOwner = AuditRows.owner(c, b.tenant());
      long aOwner = AuditRows.owner(c, a.tenant());
      for (Object[] row :
          new Object[][] {
            {"catalog", "product_updated", "product_id", "ham"},
            {"resellers", "reseller_blocked", "reseller_id", "rosa"},
            {"settings", "settings_changed", null, null},
            {"staff", "staff_invited", "invitation_id", "invitation"}
          }) {
        String column = (String) row[2];
        for (var shop : java.util.List.of(a, b)) {
          long owner = shop == a ? aOwner : bOwner;
          Object value =
              row[3] == null
                  ? null
                  : switch ((String) row[3]) {
                    case "ham" -> shop.ham();
                    case "rosa" -> shop.rosa();
                    default -> 7L;
                  };
          long id = AuditLogApiTest.entry(c, shop.tenant(), owner, (String) row[1], column, value);
          if (shop == b) mine.put((String) row[0], id);
        }
      }
    }
    // B has no quote entry: its quotes area is empty although A has none either way.
    for (String area : new String[] {"catalog", "resellers", "settings", "staff", "quotes"}) {
      var expected =
          mine.containsKey(area)
              ? java.util.List.of(mine.get(area).intValue())
              : java.util.List.<Integer>of();
      given()
          .basePath("")
          .queryParam("area", area)
          .get("/api/audit-log")
          .then()
          .statusCode(200)
          .body("items.id", is(expected));
    }
  }

  /** Plan PI8, I1: the files a business downloads, by the name in their address. */
  private static final java.util.List<String> FILES =
      java.util.List.of("orders", "sales-by-reseller", "sales-by-product", "sales-by-date");

  private static io.restassured.response.Response file(String name, String extraQuery) {
    return given()
        .basePath("")
        .accept("text/csv")
        .get("/api/exports/" + name + "?from=2026-12-01&to=2026-12-31" + extraQuery);
  }

  private static java.util.List<String> fileRecords(String name, String extraQuery) {
    var response = file(name, extraQuery);
    response.then().statusCode(200);
    return ReportFixtures.records(ReportFixtures.text(response.asByteArray()));
  }

  /** A business with one delivered, paid order in December 2026, of its own named things. */
  private static long[] reportShop(
      Connection c, String subject, String reseller, String mobile, String product)
      throws SQLException {
    long tenant = TestOwners.createBusiness(c, subject);
    long p = ReportFixtures.product(c, tenant, product, "pack", "50");
    long r = ReportFixtures.reseller(c, tenant, reseller, mobile);
    ReportFixtures.order(
        c,
        tenant,
        r,
        1,
        "delivered",
        java.time.LocalDate.parse("2026-12-10"),
        java.time.Instant.parse("2026-12-08T01:00:00Z"),
        true,
        "",
        new ReportFixtures.Line(p, product, "pack", "2", "50"));
    return new long[] {tenant, r};
  }

  @Test
  @TestSecurity(
      user = "iso-files-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-files-b")})
  void anotherBusinessesOrdersAreNeverInMyFilesWhateverTheQueryNames() throws SQLException {
    long[] a;
    long b;
    try (Connection c = dataSource.getConnection()) {
      a =
          reportShop(
              c, "iso-files-a-" + UUID.randomUUID(), "Aling Ana", "+639175550001", "Ube jam");
      b = TestOwners.createBusiness(c, "iso-files-b");
    }
    for (String name : FILES)
      assertEquals(1, fileRecords(name, "").size(), name + " is the header alone for B");
    try (Connection c = dataSource.getConnection()) {
      long p = ReportFixtures.product(c, b, "Hamonado", "pack", "50");
      long r = ReportFixtures.reseller(c, b, "Rosa", "+639171234567");
      ReportFixtures.order(
          c,
          b,
          r,
          1,
          "delivered",
          java.time.LocalDate.parse("2026-12-10"),
          java.time.Instant.parse("2026-12-08T01:00:00Z"),
          true,
          "",
          new ReportFixtures.Line(p, "Hamonado", "pack", "1", "50"));
    }
    String named = "&tenantId=" + a[0] + "&resellerId=" + a[1];
    for (String name : FILES) {
      var records = fileRecords(name, "");
      assertEquals(2, records.size(), name);
      String text = String.join("\n", records);
      for (String foreign : new String[] {"Aling Ana", "0917 555 0001", "Ube jam"})
        assertFalse(text.contains(foreign), name + " holds " + foreign);
      assertEquals(records, fileRecords(name, named), name);
    }
  }

  @Test
  void theFilesRefuseNoCredentialAndALinkTokenAndAreNotUnderTheLink() throws SQLException {
    Fixture f = fixture("files-link-" + UUID.randomUUID());
    for (String name : FILES) {
      file(name, "").then().statusCode(401);
      given()
          .basePath("")
          .header("Authorization", "Bearer " + f.token)
          .get("/api/exports/" + name + "?from=2026-12-01&to=2026-12-31")
          .then()
          .statusCode(401);
      given()
          .basePath("")
          .get("/api/order/" + f.token + "/exports/" + name + "?from=2026-12-01&to=2026-12-31")
          .then()
          .statusCode(404);
    }
  }

  /** Plan PI8, I2: a statement, for a period in December 2026. */
  private static io.restassured.response.Response statementOf(long reseller) {
    return given()
        .basePath("")
        .get("/api/resellers/" + reseller + "/statement?from=2026-12-01&to=2026-12-31");
  }

  @Test
  @TestSecurity(
      user = "iso-statement-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-statement-b")})
  void anotherBusinessesResellerHasTheStatementOfAnUnknownId() throws SQLException {
    long[] a;
    long[] b;
    try (Connection c = dataSource.getConnection()) {
      a =
          reportShop(
              c, "iso-statement-a-" + UUID.randomUUID(), "Aling Ana", "+639175550001", "Ube jam");
      b = reportShop(c, "iso-statement-b", "Rosa", "+639171234567", "Hamonado");
    }
    statementOf(b[1]).then().statusCode(200).body("resellerName", is("Rosa"));
    var foreign = statementOf(a[1]);
    var unknown = statementOf(Long.MAX_VALUE);
    foreign.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(unknown.asString(), foreign.asString());
    assertFalse(foreign.asString().contains("Aling Ana"));
  }

  @Test
  @TestSecurity(
      user = "iso-statement-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-statement-staff")})
  void aStaffMemberGetsTheSameOwnerOnlyRefusalForAnyResellersStatement() throws SQLException {
    long[] a;
    long[] b;
    try (Connection c = dataSource.getConnection()) {
      a =
          reportShop(
              c,
              "iso-statement-staff-a-" + UUID.randomUUID(),
              "Aling Ana",
              "+639175550001",
              "Ube jam");
      b =
          reportShop(
              c,
              "iso-statement-staff-b-" + UUID.randomUUID(),
              "Rosa",
              "+639171234567",
              "Hamonado");
      TestOwners.addStaff(c, b[0], "iso-statement-staff");
    }
    var own = statementOf(b[1]);
    own.then().statusCode(403).body("detail", is("Only the owner can do this"));
    assertEquals(own.asString(), statementOf(a[1]).asString());
    assertEquals(own.asString(), statementOf(Long.MAX_VALUE).asString());
  }

  @Test
  void theStatementRefusesNoCredentialAndALinkToken() throws SQLException {
    Fixture f = fixture("statement-link-" + UUID.randomUUID());
    statementOf(f.reseller).then().statusCode(401);
    given()
        .basePath("")
        .header("Authorization", "Bearer " + f.token)
        .get("/api/resellers/" + f.reseller + "/statement?from=2026-12-01&to=2026-12-31")
        .then()
        .statusCode(401);
  }

  @Test
  @TestSecurity(
      user = "iso-import-products-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-import-products-b")})
  void anImportOfProductsCreatesOnlyInTheCallersBusinessAndMayUseANameAnotherHas()
      throws SQLException {
    long a;
    long b;
    try (Connection c = dataSource.getConnection()) {
      a = TestOwners.createBusiness(c, "iso-import-products-a-" + UUID.randomUUID());
      ReportFixtures.product(c, a, "Hamonado", "pack", "50");
      b = TestOwners.createBusiness(c, "iso-import-products-b");
    }
    ImportFixtures.postProducts(
            ImportFixtures.body(
                UUID.randomUUID(),
                ImportFixtures.product("Hamonado", unitId("pack"), "120"),
                "{\"name\":\"Embutido\"," + inUnit("pc") + ",\"price\":60,\"tenantId\":" + a + "}"))
        .then()
        .statusCode(201);
    try (Connection c = dataSource.getConnection()) {
      assertEquals(
          java.util.List.of("50.00"), ImportFixtures.column(ImportFixtures.products(c, a), "price"));
      assertEquals(
          java.util.List.of("Hamonado", "Embutido"),
          ImportFixtures.column(ImportFixtures.products(c, b), "name"));
      assertEquals(java.util.List.of(), AuditRows.entries(c, a));
    }
  }

  @Test
  void theImportsRefuseNoCredentialAndALinkTokenAndAreNotUnderTheLink() throws SQLException {
    Fixture f = fixture("imports-link-" + UUID.randomUUID());
    for (String operation : new String[] {"POST imports/products", "POST imports/resellers"}) {
      String path = operation.replace("POST ", "");
      String body = AccessTable.validBody(operation);
      given()
          .basePath("")
          .contentType("application/json")
          .body(body)
          .post("/api/" + path)
          .then()
          .statusCode(401);
      given()
          .basePath("")
          .contentType("application/json")
          .header("Authorization", "Bearer " + f.token)
          .body(body)
          .post("/api/" + path)
          .then()
          .statusCode(401);
      given()
          .basePath("")
          .contentType("application/json")
          .body(body)
          .post("/api/order/" + f.token + "/" + path)
          .then()
          .statusCode(404);
    }
  }

  @Test
  @TestSecurity(
      user = "iso-import-key-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-import-key-b")})
  void anotherBusinessesImportKeyIsMyOwnFirstImportAndShowsNothingOfTheirs() throws SQLException {
    UUID key = UUID.randomUUID();
    long b;
    try (Connection c = dataSource.getConnection()) {
      long a = TestOwners.createBusiness(c, "iso-import-key-a-" + UUID.randomUUID());
      ImportFixtures.batch(c, a, "products", key, 7);
      b = TestOwners.createBusiness(c, "iso-import-key-b");
    }
    String file = ImportFixtures.body(key, ImportFixtures.product("Hamonado", unitId("pack"), "120"));
    ImportFixtures.postProducts(file).then().statusCode(201).body("created", is(1));
    ImportFixtures.postProducts(file).then().statusCode(200).body("created", is(1));
    try (Connection c = dataSource.getConnection()) {
      assertEquals(1, ImportFixtures.products(c, b).size());
    }
  }

  // Plan PI15, C-I1 and C-TR5
  @Test
  @TestSecurity(
      user = "iso-transfer-key-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-transfer-key-b")})
  void anotherBusinessesTransferKeyIsMyOwnFirstTransferAndShowsNothingOfTheirs()
      throws SQLException {
    UUID key = UUID.randomUUID();
    StockShop a;
    StockShop b;
    long aMain;
    long aCebu;
    long bMain;
    long bCebu;
    java.util.List<Object> before;
    try (Connection c = dataSource.getConnection()) {
      a = StockShop.make(c, "iso-transfer-key-a-" + UUID.randomUUID());
      aMain = BranchFixtures.first(c, a.tenant());
      aCebu = BranchFixtures.cebu(c, a.tenant());
      BranchFixtures.stock(c, aMain, a.small(), "12");
      BranchFixtures.transfer(c, aMain, aCebu, key, "Theirs");
      before = TransferApi.stored(c, a);
      b = StockShop.make(c, "iso-transfer-key-b");
      bMain = BranchFixtures.first(c, b.tenant());
      bCebu = BranchFixtures.cebu(c, b.tenant());
      BranchFixtures.stock(c, bMain, b.small(), "12");
    }
    TransferApi.send(TransferApi.body(aMain, aCebu, key, TransferApi.line(a.small(), "5")))
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    String mine = TransferApi.body(bMain, bCebu, key, TransferApi.line(b.small(), "5"));
    String made =
        TransferApi.send(mine)
            .then()
            .statusCode(201)
            .body("fromBranchId", is((int) bMain))
            .body("note", is(""))
            .extract()
            .asString();
    assertEquals(made, TransferApi.send(mine).then().statusCode(200).extract().asString());
    TransferApi.page("")
        .then()
        .statusCode(200)
        .body("items.fromBranchId", contains((int) bMain));
    try (Connection c = dataSource.getConnection()) {
      assertEquals("7", BranchFixtures.onHand(c, bMain, b.small()));
      assertEquals(before, TransferApi.stored(c, a));
    }
  }

  @Test
  @TestSecurity(
      user = "iso-import-resellers-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "iso-import-resellers-b")})
  void anImportOfResellersCreatesOnlyInTheCallersBusinessAndMayUseANumberAnotherHas()
      throws SQLException {
    UUID key = UUID.randomUUID();
    long a;
    long b;
    try (Connection c = dataSource.getConnection()) {
      a = TestOwners.createBusiness(c, "iso-import-resellers-a-" + UUID.randomUUID());
      ReportFixtures.reseller(c, a, "Rosa", "+639171234567");
      ImportFixtures.batch(c, a, "resellers", key, 7);
      b = TestOwners.createBusiness(c, "iso-import-resellers-b");
    }
    ImportFixtures.postResellers(
            ImportFixtures.body(
                key,
                ImportFixtures.reseller("Rosa", "0917 123 4567"),
                "{\"name\":\"Ana\",\"mobile\":\"09175550001\",\"tenantId\":" + a + "}"))
        .then()
        .statusCode(201)
        .body("created", is(2));
    try (Connection c = dataSource.getConnection()) {
      assertEquals(1, ImportFixtures.resellers(c, a).size());
      assertEquals(
          java.util.List.of("Rosa", "Ana"),
          ImportFixtures.column(ImportFixtures.resellers(c, b), "name"));
      assertEquals(java.util.List.of(), AuditRows.entries(c, a));
    }
  }
}
