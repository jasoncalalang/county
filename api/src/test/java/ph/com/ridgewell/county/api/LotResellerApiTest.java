package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;
import static ph.com.ridgewell.county.api.StockApi.onOrder;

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
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** A reseller is told nothing of lots or of what is expired (plan PI12, RS1). */
@QuarkusTest
class LotResellerApiTest {
  /** A key or a word of lots, a code or a date of the two lots; a quote's own expiry is none. */
  private static final Pattern OF_LOTS =
      Pattern.compile("(?i)lot|expired|B7|2027-02-13|2027-02-20");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static Response get(StockShop s, String path) {
    return given().basePath("").get("/api/order/" + s.rosaToken() + path);
  }

  private static void saysNothing(StockShop s, int status, Response response) {
    String body = response.then().statusCode(status).extract().asString();
    assertFalse(OF_LOTS.matcher(body.replace(s.rosaToken(), "")).find(), body);
  }

  @Test
  @TestSecurity(
      user = "lot-reseller",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-reseller")})
  void nothingAResellerReadsHoldsALotACodeOrAnExpiry() throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-reseller");
      StockShop.fourOfTwentyGoodToTheThirteenth(c, s);
      TestSql.execute(c, "UPDATE business SET next_order_number = 2 WHERE id = ?", s.tenant());
    }
    clock.pin(manila("2027-02-14T10:00:00"));
    var ordered = place(s.rosaToken(), by(s.smallPack(), "7"));
    saysNothing(s, 201, ordered);
    long order = ordered.jsonPath().getLong("id");
    onOrder(order, "confirm").then().statusCode(200);
    onOrder(order, "deliver").then().statusCode(200);
    // It was delivered from the good lot and from the goods in none.
    LotApi.ofOrder(order)
        .then()
        .statusCode(200)
        .body("items.code", contains("A1", null));

    saysNothing(s, 200, get(s, ""));
    saysNothing(s, 200, get(s, "/orders/" + order));
    saysNothing(s, 422, place(s.rosaToken(), by(s.smallPack(), "4")));
    long quote = StockQuoteApiTest.sent(s, by(s.smallPack(), "4"));
    saysNothing(s, 200, get(s, "/quotes"));
    saysNothing(s, 200, get(s, "/quotes/" + quote));
    saysNothing(s, 422, StockQuoteApiTest.accept(s.rosaToken(), quote));
    for (String path :
        List.of(
            "/orders/" + order + "/lots",
            "/lots",
            "/lots/expiring",
            "/stock/" + s.small() + "/lots"))
      get(s, path).then().statusCode(404);
  }
}
