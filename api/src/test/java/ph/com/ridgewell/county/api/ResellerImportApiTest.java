package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.ImportFixtures.body;
import static ph.com.ridgewell.county.api.ImportFixtures.column;
import static ph.com.ridgewell.county.api.ImportFixtures.postResellers;
import static ph.com.ridgewell.county.api.ImportFixtures.reseller;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * The import of resellers (plan PI8, B8 to B11): each row is what {@code POST /resellers} makes of
 * it, an invited reseller with a link of 90 days, and the whole file is created or none of it.
 */
@QuarkusTest
class ResellerImportApiTest {
  private static final Instant AT = manila("2026-12-24T09:30:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  private List<Map<String, Object>> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ImportFixtures.resellers(c, tenant);
    }
  }

  @Test
  @TestSecurity(
      user = "import-resellers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-resellers")})
  void everyRowBecomesAnInvitedResellerWithItsOwnLinkOfNinetyDays() throws SQLException {
    long tenant = business("import-resellers");
    clock.pin(AT);
    postResellers(
            body(
                UUID.randomUUID(),
                reseller(" Aling Rosa ", "0917 123 4567"),
                reseller("Mang Ben", "9175550001"),
                reseller("Ana", "639175550002")))
        .then()
        .statusCode(201)
        .body("created", is(3))
        .body("size()", is(1));
    var rows = stored(tenant);
    assertEquals(List.of("Aling Rosa", "Mang Ben", "Ana"), column(rows, "name"));
    assertEquals(
        List.of("+639171234567", "+639175550001", "+639175550002"), column(rows, "mobile"));
    for (var row : rows) {
      assertEquals("invited", row.get("status"));
      assertEquals(AT.plus(Duration.ofDays(90)), AuditRows.instant(row.get("token_expires_at")));
      assertEquals("{}", row.get("days"));
      given().basePath("").get("/api/order/" + row.get("token")).then().statusCode(200);
    }
    assertEquals(3, column(rows, "token").stream().distinct().count());
    given()
        .basePath("")
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .body("items.size()", is(3))
        .body("items[0].name", is("Aling Rosa"))
        .body("items[0].deliveryDays.size()", is(0));
  }

  private static final String GOOD = reseller("Good", "09175550009");

  @Test
  @TestSecurity(
      user = "import-resellers-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-resellers-refused")})
  void aRowASingleCreateWouldRefuseIsRefusedOnItsPathAndNothingIsCreated() throws SQLException {
    long tenant = business("import-resellers-refused");
    Map<String, List<String>> refusals = new LinkedHashMap<>();
    refusals.put(
        "rows[1].name",
        List.of(
            reseller("  ", "09171234567"),
            reseller("x".repeat(81), "09171234567"),
            reseller("Nul\\u0000name", "09171234567")));
    refusals.put(
        "rows[1].mobile",
        List.of(
            "{\"name\":\"No mobile\"}",
            reseller("Blank", " "),
            reseller("Short", "12345"),
            reseller("Spreadsheet", "6.39171E+11"),
            reseller("Nul", "0917\\u00001234567")));
    refusals.put("rows[1]", List.of("null"));
    List<String> wrong = new ArrayList<>();
    for (var refusal : refusals.entrySet())
      for (String row : refusal.getValue()) {
        var response = postResellers(body(UUID.randomUUID(), GOOD, row));
        var errors =
            response.statusCode() == 422 ? response.jsonPath().getMap("errors") : Map.of();
        if (!errors.keySet().equals(Set.of(refusal.getKey())))
          wrong.add(refusal.getKey() + " <- " + row + " -> " + response.statusCode() + errors);
      }
    assertEquals(List.of(), wrong);
    var several =
        postResellers(
            body(
                UUID.randomUUID(),
                reseller("First", "12345"),
                GOOD,
                reseller("Third", "6.39171E+11")));
    several.then().statusCode(422);
    String message = "Enter a Philippine mobile number";
    assertEquals(
        Map.of("rows[0].mobile", message, "rows[2].mobile", message),
        several.jsonPath().getMap("errors"));
    for (String cell : List.of("12345", "6.39171", "First", "Third"))
      assertFalse(several.asString().contains(cell), "the answer repeats " + cell);
    postResellers(body(UUID.randomUUID()))
        .then()
        .statusCode(422)
        .body("errors.rows", is("Send 1 to 500 rows"));
    postResellers("{\"rows\":[" + GOOD + "]}")
        .then()
        .statusCode(422)
        .body("errors.size()", is(1))
        .body("errors.idempotencyKey", is("must not be null"));
    assertEquals(List.of(), stored(tenant));
    postResellers(body(UUID.randomUUID(), GOOD)).then().statusCode(201);
  }

  @Test
  @TestSecurity(
      user = "import-resellers-bounds",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-resellers-bounds")})
  void noRowsAtAll501RowsOrAKeyThatIsNoUuidIsRefusedAndNothingIsCreated() throws SQLException {
    long tenant = business("import-resellers-bounds");
    String[] tooMany = new String[501];
    for (int i = 0; i < tooMany.length; i++)
      tooMany[i] = reseller("Row " + i, "0917%07d".formatted(i));
    assertRefused("rows", "{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}");
    assertRefused("rows", body(UUID.randomUUID(), tooMany));
    assertRefused("idempotencyKey", "{\"idempotencyKey\":\"key-1\",\"rows\":[" + GOOD + "]}");
    assertEquals(List.of(), stored(tenant));
    // One row fewer is a file the API takes.
    postResellers(body(UUID.randomUUID(), Arrays.copyOf(tooMany, 500)))
        .then()
        .statusCode(201)
        .body("created", is(500));
  }

  /** The body is a 422 that names this field and no other. */
  private static void assertRefused(String field, String body) {
    var response = postResellers(body);
    assertEquals(422, response.statusCode(), field);
    assertEquals(Set.of(field), response.jsonPath().getMap("errors").keySet());
  }

  @Test
  @TestSecurity(
      user = "import-resellers-extra",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-resellers-extra")})
  void aTokenAStatusAnExpiryOrATierNamedInARowChangesNothing() throws SQLException {
    long tenant = business("import-resellers-extra");
    long tier;
    try (Connection c = source.getConnection()) {
      tier =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO price_tier(tenant_id,name) VALUES (?, 'Gold') RETURNING id",
                  tenant));
    }
    clock.pin(AT);
    String token = "AAAAAAAAAAAAAAAAAAAAAA";
    postResellers(
            body(
                UUID.randomUUID(),
                "{\"name\":\"Rosa\",\"mobile\":\"09171234567\",\"token\":\""
                    + token
                    + "\",\"status\":\"active\",\"tokenExpiresAt\":\"2036-01-01T00:00:00Z\","
                    + "\"linkExpiresAt\":\"2036-01-01T00:00:00Z\",\"priceTierId\":"
                    + tier
                    + ",\"deliveryDays\":[1]}"))
        .then()
        .statusCode(201);
    var row = stored(tenant).getFirst();
    assertNotEquals(token, row.get("token"));
    assertTrue(((String) row.get("token")).matches("[A-Za-z0-9_-]{22}"));
    assertEquals("invited", row.get("status"));
    assertEquals(AT.plus(Duration.ofDays(90)), AuditRows.instant(row.get("token_expires_at")));
    assertEquals(null, row.get("price_tier_id"));
    assertEquals("{}", row.get("days"));
  }

  @Test
  @TestSecurity(
      user = "import-resellers-replay",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-resellers-replay")})
  void theSameKeyAgainIsTheFirstAnswerAndTheKeyOfAProductImportIsAConflict() throws SQLException {
    long tenant = business("import-resellers-replay");
    UUID key = UUID.randomUUID();
    String file = body(key, reseller("Rosa", "09171234567"), reseller("Ben", "09175550001"));
    postResellers(file).then().statusCode(201).body("created", is(2));
    postResellers(file).then().statusCode(200).body("created", is(2)).body("size()", is(1));
    postResellers(body(key, GOOD)).then().statusCode(200).body("created", is(2));
    assertEquals(List.of("Rosa", "Ben"), column(stored(tenant), "name"));

    UUID products = UUID.randomUUID();
    ImportFixtures.postProducts(body(products, ImportFixtures.product("Hamonado", CatalogFixtures.unitId("pack"), "120")))
        .then()
        .statusCode(201);
    postResellers(body(products, GOOD))
        .then()
        .statusCode(409)
        .body("detail", is("Idempotency key already used"));
    ImportFixtures.postProducts(body(key, ImportFixtures.product("Embutido", CatalogFixtures.unitId("pack"), "60")))
        .then()
        .statusCode(409)
        .body("detail", is("Idempotency key already used"));
    assertEquals(2, stored(tenant).size());
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("resellers", "products"), column(ImportFixtures.batches(c, tenant), "kind"));
    }
  }

  private static final String REPEATED = "This number is in the file more than once";
  private static final String TAKEN = "Another reseller already has this number";

  @Test
  @TestSecurity(
      user = "import-resellers-numbers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-resellers-numbers")})
  void aNumberRepeatedInAnySpellingOrAlreadyTakenIsRefusedOnItsRowAndNothingIsCreated()
      throws SQLException {
    long tenant = business("import-resellers-numbers");
    try (Connection c = source.getConnection()) {
      ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
    }
    var response =
        postResellers(
            body(
                UUID.randomUUID(),
                reseller("Ana", "0917 555 0001"),
                reseller("Rosa again", "9171234567"),
                reseller("Ben", "639175550001"),
                reseller("Carla", "12345"),
                reseller("Dan", "0917-123-4567"),
                reseller("Ana", "09175550003")));
    response.then().statusCode(422);
    assertEquals(
        Map.of(
            "rows[1].mobile", TAKEN,
            "rows[2].mobile", REPEATED,
            "rows[3].mobile", "Enter a Philippine mobile number",
            "rows[4].mobile", REPEATED),
        response.jsonPath().getMap("errors"));
    for (String cell : List.of("555", "123", "Rosa", "Ben"))
      assertFalse(response.asString().contains(cell), "the answer repeats " + cell);
    assertEquals(List.of("Rosa"), column(stored(tenant), "name"));
    // Two resellers may share a name.
    postResellers(
            body(
                UUID.randomUUID(), reseller("Ana", "09175550001"), reseller("Ana", "09175550003")))
        .then()
        .statusCode(201);
  }
}
