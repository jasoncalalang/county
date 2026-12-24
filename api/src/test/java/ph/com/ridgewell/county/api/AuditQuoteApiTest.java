package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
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
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * What the quote changes record (plan PI6, Q1, A5, A9): the business's create, send and cancel, by
 * whoever made them; nothing for a refusal or for a reseller's own act on their link.
 */
@QuarkusTest
class AuditQuoteApiTest {
  private static final Instant AT = manila("2026-12-23T09:30:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static Response create(DiscrepancyFixtures.Shop shop) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"resellerId\":"
                + shop.rosa()
                + ",\"lines\":[{"
                + baseOf(shop.ham())
                + ",\"quantity\":2}],\"note\":\"\",\"expiresOn\":\"2026-12-30\"}")
        .post("/api/quotes");
  }

  private static long created(DiscrepancyFixtures.Shop shop) {
    return create(shop).then().statusCode(201).extract().jsonPath().getLong("id");
  }

  private static Response act(long quote, String action) {
    return given().basePath("").post("/api/quotes/" + quote + "/" + action);
  }

  @Test
  @TestSecurity(
      user = "audit-quote-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-quote-staff")})
  void aStaffMembersCreateSendAndCancelAreEachRecordedAsTheirsAndTheResellersActsAreNot()
      throws SQLException {
    DiscrepancyFixtures.Shop shop;
    long staff;
    try (Connection c = source.getConnection()) {
      shop = DiscrepancyFixtures.shop(c, "audit-quote-owner");
      staff = TestOwners.addStaff(c, shop.tenant(), "audit-quote-staff");
    }
    clock.pin(AT);
    long sent = created(shop);
    act(sent, "send").then().statusCode(200);
    act(sent, "send").then().statusCode(409);
    long cancelled = created(shop);
    act(cancelled, "cancel").then().statusCode(200);
    act(cancelled, "cancel").then().statusCode(409);
    act(cancelled, "send").then().statusCode(409);
    act(Long.MAX_VALUE, "send").then().statusCode(404);
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"resellerId\":" + shop.rosa() + ",\"lines\":[],\"expiresOn\":\"2026-12-30\"}")
        .post("/api/quotes")
        .then()
        .statusCode(422);

    List<String> business =
        List.of("quote_created", "quote_sent", "quote_created", "quote_cancelled");
    try (Connection c = source.getConnection()) {
      assertEquals(business, AuditRows.actions(c, shop.tenant()));
      var entries = AuditRows.entries(c, shop.tenant());
      for (var entry : entries) {
        assertEquals(staff, AuditRows.id(entry, "actor_user_id"));
        assertEquals(AT, AuditCatalogApiTest.at(entry));
        assertEquals(List.of(), AuditRows.changes(c, TestSql.id(entry)));
      }
      assertEquals(sent, AuditRows.id(entries.get(0), "quote_id"));
      assertEquals(sent, AuditRows.id(entries.get(1), "quote_id"));
      assertEquals(cancelled, AuditRows.id(entries.get(2), "quote_id"));
      assertEquals(cancelled, AuditRows.id(entries.get(3), "quote_id"));
    }

    // The reseller accepts one sent quote and declines another on the link: no entry.
    long declined = created(shop);
    act(declined, "send").then().statusCode(200);
    String link = "/api/order/" + shop.rosaToken() + "/quotes/";
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
        .post(link + sent + "/accept")
        .then()
        .statusCode(201);
    given().basePath("").post(link + declined + "/decline").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(
              "quote_created", "quote_sent", "quote_created", "quote_cancelled", "quote_created",
              "quote_sent"),
          AuditRows.actions(c, shop.tenant()));
    }
  }
}
