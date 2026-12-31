package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** ADR 0018: a reseller link works for 90 days, and an expired link is a blocked one. */
@QuarkusTest
class ResellerLinkApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static final String JSON = "application/json";

  private static void assertAboutNinetyDaysAhead(Instant expiry) {
    Duration ahead = Duration.between(Instant.now(), expiry);
    assertTrue(
        ahead.minus(Duration.ofDays(90)).abs().compareTo(Duration.ofMinutes(1)) < 0,
        "expected about 90 days, got " + ahead);
  }

  private void expire(String token) throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE reseller SET token_expires_at = now() - interval '1 minute' WHERE token=?",
              token));
    }
  }

  private Instant expiryOf(String token) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ((Timestamp)
              TestSql.one(c, "SELECT token_expires_at AS at FROM reseller WHERE token=?", token)
                  .get("at"))
          .toInstant();
    }
  }

  private static String place(long product, UUID key) {
    return "{\"lines\":[{"
        + baseOf(product)
        + ",\"quantity\":1}],\"idempotencyKey\":\""
        + key
        + "\"}";
  }

  /** The owner's business with one reseller made through the API. */
  private static io.restassured.path.json.JsonPath newReseller() {
    given()
        .basePath("")
        .contentType(JSON)
        .body("{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6,7]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
    return given()
        .basePath("")
        .contentType(JSON)
        .body("{\"name\":\"Rosa\",\"mobile\":\"09171234567\"}")
        .post("/api/resellers")
        .then()
        .statusCode(201)
        .extract()
        .jsonPath();
  }

  @Test
  @TestSecurity(
      user = "link-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "link-new")})
  void aNewLinkExpiresInNinetyDaysAndStopsWorkingThen() throws SQLException {
    var reseller = newReseller();
    String token = reseller.getString("token");

    String expiresAt = reseller.getString("linkExpiresAt");
    assertNotNull(expiresAt, "linkExpiresAt is missing from the new reseller");
    assertAboutNinetyDaysAhead(Instant.parse(expiresAt));
    given()
        .basePath("")
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .body("items.find { it.id == " + reseller.getLong("id") + " }.linkExpiresAt", is(expiresAt));
    given().basePath("").get("/api/order/" + token).then().statusCode(200);

    expire(token);

    given().basePath("").get("/api/order/" + token).then().statusCode(404);
  }

  @Test
  void aLinkWorksUntilTheInstantItExpiresAndNotFromThenOn() throws SQLException {
    String token;
    Instant expiry = TestClock.manila("2026-11-20T12:00:00");
    try (Connection c = source.getConnection()) {
      var shop = DiscrepancyFixtures.shop(c, "link-exact-instant");
      assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE reseller SET token_expires_at = ? WHERE id = ?",
              Timestamp.from(expiry),
              shop.rosa()));
      token = shop.rosaToken();
    }

    clock.pin(expiry.minus(Duration.ofNanos(1_000)));
    given().basePath("").get("/api/order/" + token).then().statusCode(200);
    clock.pin(expiry);
    given().basePath("").get("/api/order/" + token).then().statusCode(404);
    clock.pin(expiry.plus(Duration.ofNanos(1_000)));
    given().basePath("").get("/api/order/" + token).then().statusCode(404);
  }

  @Test
  @TestSecurity(
      user = "link-pinned-issue",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "link-pinned-issue")})
  void aLinkIssuedAtAPinnedInstantExpiresNinetyDaysAfterIt() {
    Instant issued = TestClock.manila("2026-11-16T10:00:00.000001");
    clock.pin(issued);

    var reseller = newReseller();

    assertEquals(
        issued.plus(Duration.ofDays(90)).toString(), reseller.getString("linkExpiresAt"));
  }

  /** Real rows behind every id, so that a 404 can only come from the link. */
  record Rows(
      DiscrepancyFixtures.Shop shop, long order, long quote, String token, UUID usedKey) {}

  private Rows rows(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = DiscrepancyFixtures.shop(c, subject);
      var order =
          DiscrepancyFixtures.delivered(
              c, shop, shop.rosa(), DiscrepancyFixtures.ham(shop, "10"));
      DiscrepancyFixtures.report(c, shop, order, "owner");
      // The fixture order took number 1 behind the business's counter.
      TestSql.execute(c, "UPDATE business SET next_order_number = 2 WHERE id=?", shop.tenant());
      long quote =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,"
                      + "delivery_date,status,total,sent_at) VALUES (?,?,1,now(),current_date + 7,"
                      + "current_date + 1,'sent',120,now()) RETURNING id",
                  shop.tenant(),
                  shop.rosa()));
      CatalogFixtures.quoteLine(
          c,
          shop.tenant(),
          quote,
          new CatalogFixtures.Item(shop.ham(), "Hamonado", "pack"),
          "1",
          "120",
          "120");
      UUID usedKey = UUID.randomUUID();
      given()
          .basePath("")
          .contentType(JSON)
          .body(place(shop.ham(), usedKey))
          .post("/api/order/" + shop.rosaToken() + "/orders")
          .then()
          .statusCode(201);
      return new Rows(shop, order.id(), quote, shop.rosaToken(), usedKey);
    }
  }

  /** A valid body for every reseller operation that takes one. */
  private static String body(String operation, Rows r) {
    return switch (operation) {
      case "post /api/order/{token}/orders" -> place(r.shop.ham(), r.usedKey);
      case "post /api/order/{token}/orders/{id}/discrepancy" ->
          DiscrepancyFixtures.body(DiscrepancyFixtures.line(r.shop.ham(), "5"));
      case "post /api/order/{token}/orders/{id}/discrepancy/approve",
          "post /api/order/{token}/orders/{id}/discrepancy/decline" -> "{}";
      case "post /api/order/{token}/quotes/{id}/accept" ->
          "{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}";
      default ->
          throw new AssertionError("Add a valid body for " + operation + " to this test");
    };
  }

  private static Response call(String method, String path, Rows r, String operation, boolean hasBody) {
    String url = path.replace("{token}", r.token);
    if (url.contains("{id}")) {
      long id = path.contains("/quotes/") ? r.quote : r.order;
      url = url.replace("{id}", String.valueOf(id));
    }
    assertFalse(url.contains("{"), "Teach this test the parameters of " + path);
    var request = given().basePath("");
    if (hasBody) request = request.contentType(JSON).body(body(operation, r));
    return request.request(method.toUpperCase(), url);
  }

  /** Every operation under /api/order/{token} in the contract, as {method, path, hasBody}. */
  @SuppressWarnings("unchecked")
  private static List<String[]> resellerOperations() {
    Map<String, Map<String, Object>> paths =
        given()
            .basePath("")
            .accept(JSON)
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getMap("paths");
    var operations = new java.util.ArrayList<String[]>();
    for (var path : paths.entrySet()) {
      if (!path.getKey().startsWith("/api/order/{token}")) continue;
      for (String method : List.of("get", "post", "put", "patch", "delete"))
        if (path.getValue().get(method) instanceof Map<?, ?> operation)
          operations.add(
              new String[] {method, path.getKey(), String.valueOf(operation.containsKey("requestBody"))});
    }
    assertTrue(operations.size() >= 12, "Found only " + operations.size() + " reseller operations");
    return operations;
  }

  @Test
  void everyResellerOperationRefusesAnExpiredLinkWithNotFound() throws SQLException {
    var r = rows("link-walk-" + UUID.randomUUID());
    var operations = resellerOperations();

    for (var o : operations) {
      String name = o[0] + " " + o[1];
      int status = call(o[0], o[1], r, name, Boolean.parseBoolean(o[2])).statusCode();
      assertNotEquals(404, status, "A current link must reach " + name);
    }
    expire(r.token);

    for (var o : operations) {
      String name = o[0] + " " + o[1];
      var response = call(o[0], o[1], r, name, Boolean.parseBoolean(o[2]));
      assertEquals(404, response.statusCode(), "An expired link must not reach " + name);
    }
  }

  @Test
  void expiredBlockedUnknownAndMalformedLinksAnswerIdentically() throws SQLException {
    var r = rows("link-same-" + UUID.randomUUID());
    String expired = r.shop.benToken();
    String blocked = r.token;
    expire(expired);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE reseller SET status='blocked' WHERE token=?", blocked);
    }
    String unknown = DiscrepancyFixtures.token();

    for (String request : new String[] {"catalog", "place"}) {
      byte[] reference = null;
      String referenceType = null;
      for (String token : new String[] {expired, blocked, unknown, "short", "not a token at all!!"}) {
        Response response =
            request.equals("catalog")
                ? given().basePath("").get("/api/order/" + token.replace(" ", "%20"))
                : given()
                    .basePath("")
                    .contentType(JSON)
                    .body(place(r.shop.ham(), r.usedKey))
                    .post("/api/order/" + token.replace(" ", "%20") + "/orders");
        assertEquals(404, response.statusCode(), request + " " + token.length());
        if (reference == null) {
          reference = response.asByteArray();
          referenceType = response.contentType();
        }
        assertArrayEquals(reference, response.asByteArray(), request + " " + token.length());
        assertEquals(referenceType, response.contentType(), request + " " + token.length());
      }
      assertEquals("application/problem+json", referenceType);
    }
  }

  @Test
  void usingALinkDoesNotChangeItsExpiry() throws SQLException {
    var r = rows("link-use-" + UUID.randomUUID());
    Instant before = expiryOf(r.token);

    given().basePath("").get("/api/order/" + r.token).then().statusCode(200);
    given()
        .basePath("")
        .contentType(JSON)
        .body(place(r.shop.ham(), UUID.randomUUID()))
        .post("/api/order/" + r.token + "/orders")
        .then()
        .statusCode(201);

    assertEquals(before, expiryOf(r.token));
  }

  private static io.restassured.path.json.JsonPath action(long reseller, String action) {
    return given()
        .basePath("")
        .post("/api/resellers/" + reseller + "/" + action)
        .then()
        .statusCode(200)
        .extract()
        .jsonPath();
  }

  @Test
  @TestSecurity(
      user = "link-reissue",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "link-reissue")})
  void reissuingGivesANewTokenAndAFreshNinetyDaysEvenAfterExpiry() throws SQLException {
    var reseller = newReseller();
    long id = reseller.getLong("id");
    String old = reseller.getString("token");
    expire(old);

    var reissued = action(id, "reissue-link");

    String token = reissued.getString("token");
    assertNotNull(reissued.getString("linkExpiresAt"));
    assertAboutNinetyDaysAhead(Instant.parse(reissued.getString("linkExpiresAt")));
    assertTrue(token.matches("[A-Za-z0-9_-]{22}"), token);
    assertNotEquals(old, token);
    assertTrue(reissued.getString("orderLink").endsWith("/order/" + token));
    given().basePath("").get("/api/order/" + old).then().statusCode(404);
    given().basePath("").get("/api/order/" + token).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "link-unblock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "link-unblock")})
  void unblockingDoesNotRenewOrReviveAnExpiredLink() throws SQLException {
    var reseller = newReseller();
    long id = reseller.getLong("id");
    String token = reseller.getString("token");
    expire(token);
    Instant expired = expiryOf(token);
    action(id, "block");

    var unblocked = action(id, "unblock");

    assertEquals("invited", unblocked.getString("status"));
    assertEquals(expired, Instant.parse(unblocked.getString("linkExpiresAt")));
    assertEquals(expired, expiryOf(token));
    assertEquals(token, unblocked.getString("token"));
    given().basePath("").get("/api/order/" + token).then().statusCode(404);
  }

  @Test
  @TestSecurity(
      user = "link-blocked-reissue",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "link-blocked-reissue")})
  void reissuingABlockedResellersLinkLeavesThemBlocked() {
    var reseller = newReseller();
    long id = reseller.getLong("id");
    action(id, "block");

    var reissued = action(id, "reissue-link");

    assertEquals("blocked", reissued.getString("status"));
    String token = reissued.getString("token");
    given().basePath("").get("/api/order/" + token).then().statusCode(404);
    assertEquals("invited", action(id, "unblock").getString("status"));
    given().basePath("").get("/api/order/" + token).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "link-body",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "link-body")})
  void aBodyCannotSetOrExtendTheExpiry() throws SQLException {
    given()
        .basePath("")
        .contentType(JSON)
        .body("{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6,7]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
    String far = "\"linkExpiresAt\":\"2099-01-01T00:00:00Z\",\"tokenExpiresAt\":\"2099-01-01T00:00:00Z\"";

    var created =
        given()
            .basePath("")
            .contentType(JSON)
            .body("{\"name\":\"Rosa\",\"mobile\":\"09171234567\"," + far + "}")
            .post("/api/resellers")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    String token = created.getString("token");
    assertNotNull(created.getString("linkExpiresAt"));
    assertAboutNinetyDaysAhead(Instant.parse(created.getString("linkExpiresAt")));

    expire(token);
    Instant expired = expiryOf(token);
    var updated =
        given()
            .basePath("")
            .contentType(JSON)
            .body("{\"name\":\"Rosa B\",\"mobile\":\"09171234567\"," + far + "}")
            .put("/api/resellers/" + created.getLong("id"))
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();

    assertEquals("Rosa B", updated.getString("name"));
    assertEquals(expired, expiryOf(token));
    assertEquals(expired, Instant.parse(updated.getString("linkExpiresAt")));
    given().basePath("").get("/api/order/" + token).then().statusCode(404);
  }

  /** The names of what an answer holds, wherever it is, as {@code lines.quantity}. */
  private static Set<String> keysOf(Response answer) {
    Set<String> keys = new TreeSet<>();
    Object body = answer.jsonPath().get("$");
    collect("", body, keys);
    return keys;
  }

  private static void collect(String at, Object value, Set<String> keys) {
    if (value instanceof List<?> items) items.forEach(item -> collect(at, item, keys));
    if (value instanceof Map<?, ?> object)
      object.forEach(
          (key, inside) -> {
            String name = at.isEmpty() ? key.toString() : at + "." + key;
            keys.add(name);
            if (!at.equals("errors") && !name.equals("errors")) collect(name, inside, keys);
          });
  }

  private static Set<String> keys(String... names) {
    return new TreeSet<>(List.of(names));
  }

  private static Set<String> and(Set<String> some, String... more) {
    Set<String> all = new TreeSet<>(some);
    all.addAll(List.of(more));
    return all;
  }

  private static final Set<String> CATALOG =
      keys(
          "businessName", "closesAt", "cutoff", "deliveryDate", "opensAt", "orderingOpen",
          "products", "products.fractional", "products.id", "products.minOrderQuantity",
          "products.name", "products.orderedQuantity", "products.sellingUnits",
          "products.sellingUnits.contains", "products.sellingUnits.fractional",
          "products.sellingUnits.id", "products.sellingUnits.price", "products.sellingUnits.unit",
          "products.sellingUnits.variantId", "products.sellingUnits.variantLabel",
          "products.unit", "recentOrders", "resellerName");

  private static final Set<String> ORDER =
      keys(
          "cancelledAt", "confirmedAt", "deliveredAt", "deliveryDate", "events", "id", "lines",
          "lines.fractional", "lines.price", "lines.productId", "lines.productName",
          "lines.quantity", "lines.sellingUnitId", "lines.total", "lines.unit",
          "lines.variantLabel", "note", "number", "paid", "paidAt", "placedAt", "resellerId",
          "resellerName", "status", "total");

  /** The same once something was done to it. */
  private static final Set<String> ORDER_DONE =
      and(
          ORDER,
          "events.actorName", "events.actorRole", "events.actorType", "events.at",
          "events.fromStatus", "events.paid", "events.toStatus");

  /** The price list once there is an order. */
  private static final Set<String> CATALOG_AFTER =
      and(
          CATALOG,
          "recentOrders.deliveryDate", "recentOrders.id", "recentOrders.number",
          "recentOrders.placedAt", "recentOrders.status", "recentOrders.total");

  private static final Set<String> QUOTE =
      keys(
          "acceptedAt", "acceptedOrderId", "cancelledAt", "createdAt", "declinedAt",
          "deliveryDate", "expiresOn", "id", "lines", "lines.fractional", "lines.price",
          "lines.productId", "lines.productName", "lines.quantity", "lines.sellingUnitId",
          "lines.total", "lines.unit", "lines.variantLabel", "note", "number", "resellerId",
          "resellerName", "sentAt", "status", "total");

  private static final Set<String> QUOTES =
      keys(
          "createdAt", "deliveryDate", "expiresOn", "id", "number", "resellerId", "resellerName",
          "status", "total");

  private static final Set<String> REPORT =
      keys(
          "filedAt", "filedBy", "id", "lines", "lines.fractional", "lines.orderedQuantity",
          "lines.price", "lines.productId", "lines.productName", "lines.receivedQuantity",
          "lines.sellingUnitId", "lines.shortfallTotal", "lines.unit", "lines.variantLabel",
          "note", "orderId", "orderNumber", "resolutionNote", "resolvedAt", "resolvedBy",
          "shortfallTotal", "status");

  private static final Set<String> REFUSAL =
      keys(
          "detail", "errors", "status", "title", "type");

  // Plan PI15, B-X1
  @Test
  @TestSecurity(
      user = "link-names-no-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "link-names-no-branch")})
  void nothingALinkAnswersNamesABranch() throws SQLException {
    StockShop s;
    List<Long> quotes = new ArrayList<>();
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "link-names-no-branch");
      long cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.rosa(), cebu);
      BranchFixtures.stock(c, cebu, s.small(), "20");
    }
    for (int i = 0; i < 2; i++) {
      long quote =
          SellingUnitQuoteApiTest.create(
                  s.rosa(), "{\"sellingUnitId\":" + s.smallPack() + ",\"quantity\":3}")
              .then()
              .statusCode(201)
              .extract()
              .jsonPath()
              .getLong("id");
      given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
      quotes.add(quote);
    }
    String link = "/api/order/" + s.rosaToken();
    Map<String, Set<String>> expected = new LinkedHashMap<>();
    Map<String, Set<String>> answered = new LinkedHashMap<>();
    List<String> named = new ArrayList<>();
    var asked =
        new Object() {
          Response of(String name, Set<String> keys, Response answer) {
            expected.put(name, keys);
            answered.put(name, keysOf(answer));
            String body = answer.asString().toLowerCase(Locale.ROOT);
            if (body.contains("branch") || body.contains("cebu")) named.add(name);
            return answer;
          }
        };
    asked.of("price list", CATALOG, given().basePath("").get(link));
    var placed =
        asked.of(
            "place",
            ORDER,
            SellingUnitOrderingApiTest.place(
                s.rosaToken(), SellingUnitOrderingApiTest.by(s.smallPack(), "2")));
    asked.of(
        "refused",
        REFUSAL,
        SellingUnitOrderingApiTest.place(
            s.rosaToken(), SellingUnitOrderingApiTest.by(s.smallPack(), "99")));
    long order = placed.jsonPath().getLong("id");
    asked.of("order", ORDER, given().basePath("").get(link + "/orders/" + order));
    asked.of("quotes", QUOTES, given().basePath("").get(link + "/quotes"));
    asked.of("quote", QUOTE, given().basePath("").get(link + "/quotes/" + quotes.get(0)));
    var accepted =
        asked.of(
            "accept",
            ORDER,
            ClockFixtures.json()
                .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
                .post(link + "/quotes/" + quotes.get(0) + "/accept"));
    asked.of(
        "decline",
        QUOTE,
        given().basePath("").post(link + "/quotes/" + quotes.get(1) + "/decline"));
    asked.of(
        "cancel",
        ORDER_DONE,
        given()
            .basePath("")
            .post(link + "/orders/" + accepted.jsonPath().getLong("id") + "/cancel"));
    StockApi.onOrder(order, "confirm").then().statusCode(200);
    StockApi.onOrder(order, "deliver").then().statusCode(200);
    asked.of(
        "report",
        REPORT,
        DiscrepancyFixtures.fileAsReseller(
            s.rosaToken(),
            order,
            DiscrepancyFixtures.body(
                "{\"sellingUnitId\":" + s.smallPack() + ",\"receivedQuantity\":1}")));
    asked.of("the report", REPORT, DiscrepancyFixtures.readAsReseller(s.rosaToken(), order));
    DiscrepancyFixtures.resolveAsOwner(order, "approve", "{}").then().statusCode(200);
    asked.of(
        "the order it corrected",
        ORDER_DONE,
        given().basePath("").get(link + "/orders/" + order));
    asked.of("price list after", CATALOG_AFTER, given().basePath("").get(link));
    assertEquals(expected, answered);
    assertEquals(List.of(), named);
  }
}
