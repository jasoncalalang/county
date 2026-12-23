package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * What the owner's catalog changes record (plan PI6, C1 to C5, G3): one entry per change that
 * changed a stored value, by the caller, at the pinned time, with the fields that differ; none for
 * a save that changes nothing or is refused.
 */
@QuarkusTest
class AuditCatalogApiTest {
  private static final Instant AT = manila("2026-12-23T10:15:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static RequestSpecification api() {
    return given().basePath("").contentType("application/json");
  }

  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  private List<Map<String, Object>> entries(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, tenant);
    }
  }

  private List<String> changes(Map<String, Object> entry) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.changes(c, TestSql.id(entry));
    }
  }

  private long owner(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.owner(c, tenant);
    }
  }

  static Instant at(Map<String, Object> entry) {
    Object at = entry.get("at");
    return at instanceof Timestamp t ? t.toInstant() : ((OffsetDateTime) at).toInstant();
  }

  private static Response putProduct(long id, String body) {
    return api().body(body).put("/api/products/" + id);
  }

  @Test
  @TestSecurity(
      user = "audit-product-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-product-created")})
  void creatingAProductRecordsItsFiveValuesByTheCallerAtThePinnedTime() throws SQLException {
    var shop = shop("audit-product-created");
    clock.pin(AT);
    long id =
        api()
            .body(
                "{\"name\":\"Longganisa\",\"unit\":\"kg\",\"price\":95.5,\"active\":false,"
                    + "\"minOrderQuantity\":1.5}")
            .post("/api/products")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    assertEquals(1, entries(shop.tenant()).size());
    var entry = entries(shop.tenant()).getFirst();
    assertEquals("product_created", entry.get("action"));
    assertEquals(owner(shop.tenant()), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AT, at(entry));
    assertEquals(id, AuditRows.id(entry, "product_id"));
    assertEquals(
        List.of(
            "name null -> Longganisa",
            "unit null -> kg",
            "price null -> 95.50",
            "active null -> false",
            "min_order_quantity null -> 1.5"),
        changes(entry));
  }

  @Test
  @TestSecurity(
      user = "audit-product-updated",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-product-updated")})
  void savingAProductRecordsOnlyTheFieldsThatDifferAndTheSameSaveAgainNothing()
      throws SQLException {
    var shop = shop("audit-product-updated");
    clock.pin(AT);
    String body = "{\"name\":\"Hamonado\",\"unit\":\"pack\",\"price\":135}";
    putProduct(shop.ham(), body).then().statusCode(200);
    putProduct(shop.ham(), body).then().statusCode(200);
    putProduct(shop.ham(), "{\"name\":\"Hamonado\",\"unit\":\"pack\",\"price\":135.00}")
        .then()
        .statusCode(200);
    var entries = entries(shop.tenant());
    assertEquals(1, entries.size());
    assertEquals("product_updated", entries.getFirst().get("action"));
    assertEquals(shop.ham(), AuditRows.id(entries.getFirst(), "product_id"));
    assertEquals(AT, at(entries.getFirst()));
    assertEquals(List.of("price 120.00 -> 135.00"), changes(entries.getFirst()));

    putProduct(
            shop.ham(),
            "{\"name\":\"Hamonado Special\",\"unit\":\"kg\",\"price\":135,\"active\":false,"
                + "\"minOrderQuantity\":2}")
        .then()
        .statusCode(200);
    assertEquals(2, entries(shop.tenant()).size());
    var second = entries(shop.tenant()).getLast();
    assertEquals(
        List.of(
            "name Hamonado -> Hamonado Special",
            "unit pack -> kg",
            "active true -> false",
            "min_order_quantity 0 -> 2"),
        changes(second));
  }

  @Test
  @TestSecurity(
      user = "audit-product-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-product-refused")})
  void aRefusedProductSaveRecordsNothing() throws SQLException {
    var shop = shop("audit-product-refused");
    // 422 at the boundary, and 422 from the service's own rule.
    putProduct(shop.ham(), "{\"name\":\"Hamonado\",\"unit\":\"pack\",\"price\":0}")
        .then()
        .statusCode(422);
    putProduct(
            shop.ham(),
            "{\"name\":\"Hamonado\",\"unit\":\"pack\",\"price\":130,\"minOrderQuantity\":1.5}")
        .then()
        .statusCode(422);
    // 409: the name of another active product.
    putProduct(shop.ham(), "{\"name\":\"Rice\",\"unit\":\"pack\",\"price\":130}")
        .then()
        .statusCode(409);
    api()
        .body("{\"name\":\"Rice\",\"unit\":\"kg\",\"price\":130}")
        .post("/api/products")
        .then()
        .statusCode(409);
    // 409: the unit of a product that has been ordered.
    try (Connection c = source.getConnection()) {
      DiscrepancyFixtures.order(c, shop, shop.rosa(), "placed", DiscrepancyFixtures.rice(shop, "2"));
    }
    putProduct(shop.rice(), "{\"name\":\"Rice\",\"unit\":\"pc\",\"price\":130}")
        .then()
        .statusCode(409);
    // 404: no such product.
    putProduct(Long.MAX_VALUE, "{\"name\":\"Ghost\",\"unit\":\"pack\",\"price\":130}")
        .then()
        .statusCode(404);
    assertEquals(List.of(), entries(shop.tenant()));

    putProduct(shop.rice(), "{\"name\":\"Rice\",\"unit\":\"kg\",\"price\":130}")
        .then()
        .statusCode(200);
    assertEquals(1, entries(shop.tenant()).size());
  }

  @Test
  @TestSecurity(
      user = "audit-product-forged",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-product-forged")})
  void anActorTenantOrTimeNamedInTheRequestChangesNothingInTheEntry() throws SQLException {
    var shop = shop("audit-product-forged");
    var other = shop("audit-product-forged-other");
    clock.pin(AT);
    api()
        .header("X-Actor", owner(other.tenant()))
        .body(
            "{\"name\":\"Hamonado\",\"unit\":\"pack\",\"price\":150,\"actorUserId\":"
                + owner(other.tenant())
                + ",\"tenantId\":"
                + other.tenant()
                + ",\"at\":\"2020-01-01T00:00:00Z\"}")
        .put("/api/products/" + shop.ham())
        .then()
        .statusCode(200);
    assertEquals(1, entries(shop.tenant()).size());
    var entry = entries(shop.tenant()).getFirst();
    assertEquals(owner(shop.tenant()), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AT, at(entry));
    assertEquals(List.of("price 120.00 -> 150.00"), changes(entry));
    assertEquals(List.of(), entries(other.tenant()));
  }
}
