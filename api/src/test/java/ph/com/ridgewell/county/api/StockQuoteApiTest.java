package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Accepting a quote is a placement, and is held to what is available (plan PI11, Q1 to Q3). */
@QuarkusTest
class StockQuoteApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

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

  private static String path(String token, long quote) {
    return "/api/order/" + token + "/quotes/" + quote;
  }

  private static Response read(StockShop s, long quote) {
    return given().basePath("").get(path(s.rosaToken(), quote));
  }

  static Response accept(String token, long quote) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
        .post(path(token, quote) + "/accept");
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
        accept(s.rosaToken(), quote),
        Map.of("lines[0].quantity", "Only 5 Pack of Tocino 250 g left"));
    read(s, quote).then().statusCode(200).body("status", is("sent"));
    assertEquals(List.of("next 1"), orderBook(s));

    StockApi.adjust(s.small(), "received", "3").then().statusCode(201);
    accept(s.rosaToken(), quote).then().statusCode(201).body("number", is(1));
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
    String message = "These lines need 31 Pack of Tocino 250 g; only 30 left";
    assertEquals(
        List.of("Tocino", "Tocino", "Puto"), read(s, quote).jsonPath().getList("lines.productName"));
    refused(
        accept(s.rosaToken(), quote),
        Map.of("lines[0].quantity", message, "lines[1].quantity", message));
  }

  // Plan PI12, AV4
  @Test
  @TestSecurity(
      user = "stock-quote-expired-goods",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-quote-expired-goods")})
  void aQuoteThatOnlyExpiredGoodsCouldFillIsNotAccepted() throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "stock-quote-expired-goods");
      StockShop.fourOfTwentyGoodToTheThirteenth(c, s);
      TestSql.execute(c, "UPDATE business SET next_order_number = 2 WHERE id = ?", s.tenant());
    }
    clock.pin(manila("2027-02-14T10:00:00"));
    long quote = sent(s, by(s.smallPack(), "11"));
    long enough = sent(s, by(s.smallPack(), "10"));
    refused(
        accept(s.rosaToken(), quote),
        Map.of("lines[0].quantity", "Only 10 Pack of Tocino 250 g left"));
    read(s, quote).then().statusCode(200).body("status", is("sent"));
    accept(s.rosaToken(), enough).then().statusCode(201).body("number", is(2));
  }

  // Q2
  @Test
  @TestSecurity(
      user = "stock-quote-offer",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-quote-offer")})
  void moreThanIsAvailableCanBeOffered() throws SQLException {
    var s = shop("stock-quote-offer", "0");
    long quote = sent(s, by(s.smallPack(), "8"));
    read(s, quote).then().statusCode(200).body("status", is("sent"));
  }

  // Q3
  @Test
  @TestSecurity(
      user = "stock-quote-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-quote-again")})
  void aQuoteAcceptedAgainIsAnsweredThoughNothingIsLeft() throws SQLException {
    var s = shop("stock-quote-again", "8");
    long quote = sent(s, by(s.smallPack(), "8"));
    int order = accept(s.rosaToken(), quote).then().statusCode(201).extract().path("id");
    refused(
        place(s.benToken(), by(s.smallPack(), "1")),
        Map.of("lines[0].quantity", "Tocino 250 g is out of stock"));

    accept(s.rosaToken(), quote).then().statusCode(200).body("id", is(order));
    assertEquals(List.of("1 placed", "next 2"), orderBook(s));
  }

  /** A quote for 8 with 5 available can no longer be accepted, and no figure is shown. */
  private void isNow(String status, StockShop s, long quote) throws SQLException {
    accept(s.rosaToken(), quote)
        .then()
        .statusCode(409)
        .body("detail", is("Quote is now " + status))
        .body("errors", is(Map.of()));
    assertEquals(List.of("next 1"), orderBook(s));
  }

  // T3. Stock is the last gate of an acceptance too.
  @Test
  @TestSecurity(
      user = "stock-quote-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-quote-expired")})
  void anExpiredQuoteAboveWhatIsAvailableShowsNoFigureOfIt() throws SQLException {
    var s = shop("stock-quote-expired", "5");
    long quote = sent(s, by(s.smallPack(), "8"));
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE quote SET expires_on = '2026-01-01' WHERE id = ?", quote);
    }
    isNow("expired", s, quote);
  }

  // T3
  @Test
  @TestSecurity(
      user = "stock-quote-cancelled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-quote-cancelled")})
  void aCancelledQuoteAboveWhatIsAvailableShowsNoFigureOfIt() throws SQLException {
    var s = shop("stock-quote-cancelled", "5");
    long quote = sent(s, by(s.smallPack(), "8"));
    given().basePath("").post("/api/quotes/" + quote + "/cancel").then().statusCode(200);
    isNow("cancelled", s, quote);
  }
}
