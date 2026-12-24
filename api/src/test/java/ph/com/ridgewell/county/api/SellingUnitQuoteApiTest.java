package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A quote's lines name what is offered (plan PI9, Q1 and Q2). */
@QuarkusTest
class SellingUnitQuoteApiTest {
  @Inject AgroalDataSource source;

  static Response create(long reseller, String... lines) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"resellerId\":"
                + reseller
                + ",\"lines\":["
                + String.join(",", lines)
                + "],\"note\":\"\",\"expiresOn\":\"2099-01-01\"}")
        .post("/api/quotes");
  }

  private static Response post(String path, String body) {
    return given().basePath("").contentType("application/json").body(body).post(path);
  }

  private static int i(long id) {
    return (int) id;
  }

  private CaseShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = CaseShop.make(c, subject);
      SellingUnitFixtures.tierPrice(c, s.tenant(), s.crate(), s.gold(), "2200");
      return s;
    }
  }

  /** The one line of a quote, or of the order it became: 2 Case at the price it was quoted. */
  private static ValidatableResponse theLineIsTwoCases(CaseShop s, Response view) {
    return view.then()
        .body("lines.sellingUnitId", contains(i(s.crate())))
        .body("lines.productId", contains(i(s.ham())))
        .body("lines.unit", contains("Case"))
        .body("lines.quantity", contains(2))
        .body("lines.price", contains(2200.0f))
        .body("lines.total", contains(4400.0f))
        .body("total", is(4400.0f));
  }

  // Q1
  @Test
  @TestSecurity(
      user = "selling-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-quote")})
  void aQuoteOffersASellingUnitAtTheResellersPriceForIt() throws SQLException {
    CaseShop s = shop("selling-quote");
    var created = create(s.base().rosa(), by(s.crate(), "2"));
    theLineIsTwoCases(s, created).statusCode(201);
    long quote = created.jsonPath().getLong("id");
    theLineIsTwoCases(s, given().basePath("").get("/api/quotes/" + quote)).statusCode(200);
  }

  private static void refused(Response response, String field) {
    response.then().statusCode(422).body("errors.keySet()", contains(field));
  }

  // Q1
  @Test
  @TestSecurity(
      user = "selling-quote-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-quote-refused")})
  void aQuoteOfWhatCannotBeOrderedIsRefusedOnItsLine() throws SQLException {
    CaseShop s = shop("selling-quote-refused");
    long rosa = s.base().rosa();
    refused(create(rosa, by(s.crate(), "0.5")), "lines[0].quantity");
    for (String id : List.of("0", "-1", "\"many\""))
      refused(
          create(rosa, "{\"sellingUnitId\":" + id + ",\"quantity\":1}"), "lines[0].sellingUnitId");
    try (Connection c = source.getConnection()) {
      SellingUnitFixtures.retire(c, s.crate());
    }
    refused(create(rosa, by(s.crate(), "2")), "lines[0].sellingUnitId");
    given().basePath("").get("/api/quotes").then().body("items", empty());
  }

  // Q2: with the trigger that fills an old release's lines off.
  @Test
  @TestSecurity(
      user = "selling-quote-accepted",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-quote-accepted")})
  void anAcceptedQuoteIsOrderedAsItWasOfferedThoughTheUnitWasRepricedAndRetired()
      throws SQLException {
    CaseShop s = shop("selling-quote-accepted");
    try (Connection c = source.getConnection()) {
      SellingUnitFixtures.lineTriggers(c, "DISABLE");
      try {
        long quote =
            create(s.base().rosa(), by(s.crate(), "2"))
                .then()
                .statusCode(201)
                .extract()
                .jsonPath()
                .getLong("id");
        given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
        TestSql.execute(
            c, "UPDATE selling_unit SET price = 1, active = false WHERE id = ?", s.crate());
        TestSql.execute(
            c, "UPDATE selling_unit_tier_price SET price = 1 WHERE tenant_id = ?", s.tenant());
        String offered = "/api/order/" + s.rosa() + "/quotes/" + quote;
        theLineIsTwoCases(s, given().basePath("").get(offered)).statusCode(200);
        var accepted =
            post(offered + "/accept", "{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}");
        theLineIsTwoCases(s, accepted).statusCode(201);
        assertEquals(
            List.of(s.crate() + " Case 24 48.000 pack pc"),
            SellingUnitOrderingApiTest.stored(c, accepted.jsonPath().getLong("id")));
      } finally {
        SellingUnitFixtures.lineTriggers(c, "ENABLE");
      }
    }
  }
}
