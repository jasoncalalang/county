package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.StockPlacementApiTest.refused;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Accepting a quote is a placement, and is held to what is available (plan PI11, Q1 to Q3). */
@QuarkusTest
class StockQuoteApiTest {
  @Inject AgroalDataSource source;

  /** A shop with this much of the 250 g Tocino, tracked. */
  private StockShop shop(String subject, String onHand) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      StockShop.track(c, s.small(), onHand);
      return s;
    }
  }

  /** The id of a quote of the signed-in owner to Rosa, sent. */
  static long sent(StockShop s, String... lines) {
    long quote =
        SellingUnitQuoteApiTest.create(s.rosa(), lines)
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
    return quote;
  }

  private static String path(StockShop s, long quote) {
    return "/api/order/" + s.rosaToken() + "/quotes/" + quote;
  }

  static Response accept(StockShop s, long quote) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
        .post(path(s, quote) + "/accept");
  }

  private List<String> orderBook(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.orderBook(c);
    }
  }

  // Q1
  @Test
  @TestSecurity(
      user = "stock-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-quote")})
  void aQuoteForMoreThanIsAvailableIsAcceptedOnceThereIsEnough() throws SQLException {
    var s = shop("stock-quote", "5");
    long quote = sent(s, by(s.smallPack(), "8"));

    refused(
        accept(s, quote), Map.of("lines[0].quantity", "Only 5 Pack of Tocino 250 g left"));
    given().basePath("").get(path(s, quote)).then().statusCode(200).body("status", is("sent"));
    assertEquals(List.of("next 1"), orderBook(s));

    StockApi.adjust(s.small(), "received", "3").then().statusCode(201);
    accept(s, quote).then().statusCode(201).body("number", is(1));
    assertEquals(
        List.of("250 g 8 8 0", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
  }

  // Q1. The quote is the offer (ADR 0012): its lines are named by their place on it, in its words.
  @Test
  @TestSecurity(
      user = "stock-quote-words",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-quote-words")})
  void aRefusedAcceptanceReadsAsTheQuoteDoes() throws SQLException {
    var s = shop("stock-quote-words", "30");
    long quote =
        sent(s, by(s.putoPack(), "500"), by(s.smallPack(), "7"), by(s.smallCase(), "1"));
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product SET name = 'Tosino' WHERE id = ?", s.tocino());
      TestSql.execute(c, "UPDATE product_variant SET label = 'Small' WHERE id = ?", s.small());
      UnitFixtures.rename(c, UnitFixtures.seeded(c, s.tenant(), "pack"), "Packet");
    }
    String message = "These lines need 31 Pack of Tocino 250 g; 30 are left";
    List<String> names =
        given().basePath("").get(path(s, quote)).jsonPath().getList("lines.productName");
    assertEquals(List.of("Tocino", "Tocino", "Puto"), names);
    refused(
        accept(s, quote), Map.of("lines[0].quantity", message, "lines[1].quantity", message));
  }
}
