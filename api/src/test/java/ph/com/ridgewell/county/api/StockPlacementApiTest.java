package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;
import static ph.com.ridgewell.county.api.StockApi.opening;
import static ph.com.ridgewell.county.api.StockShop.line;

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

/** An order above what is available is refused, naming its short lines (plan PI11, G1 to G10). */
@QuarkusTest
class StockPlacementApiTest {
  @Inject AgroalDataSource source;

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  /** The same with this much of the 250 g Tocino, tracked. */
  private StockShop shop(String subject, String onHand) throws SQLException {
    var s = shop(subject);
    track(s.small(), onHand);
    return s;
  }

  private void track(long variant, String onHand) throws SQLException {
    try (Connection c = source.getConnection()) {
      StockShop.track(c, variant, onHand);
    }
  }

  private List<String> orderBook(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.orderBook(c);
    }
  }

  static void refused(Response response, Map<String, String> errors) {
    response.then().statusCode(422).body("errors", is(errors));
  }

  private static void refused(Response response, String message) {
    refused(response, Map.of("lines[0].quantity", message));
  }

  // G1
  @Test
  void anOrderOfMoreThanIsAvailableIsRefusedWithWhatIsLeft() throws SQLException {
    var s = shop("stock-place", "10");
    refused(
        place(s.rosaToken(), by(s.smallPack(), "11")), "Only 10 Pack of Tocino 250 g left");
    assertEquals(List.of("next 1"), orderBook(s));

    place(s.rosaToken(), by(s.smallPack(), "10")).then().statusCode(201).body("number", is(1));
    refused(place(s.benToken(), by(s.smallPack(), "1")), "Tocino 250 g is out of stock");
    assertEquals(List.of("1 placed", "next 2"), orderBook(s));
  }

  // G2
  @Test
  void theLinesOfAVariantAreCountedTogetherAndEachSaysWhatTheyNeed() throws SQLException {
    var s = shop("stock-place-together", "30");
    String message = "These lines need 31 Pack of Tocino 250 g; 30 are left";
    refused(
        place(s.rosaToken(), by(s.smallCase(), "1"), by(s.smallPack(), "7")),
        Map.of("lines[0].quantity", message, "lines[1].quantity", message));
    place(s.rosaToken(), by(s.smallCase(), "1"), by(s.smallPack(), "6")).then().statusCode(201);
  }

  // G2
  @Test
  void whatIsLeftIsToldByTheUnitOfTheLineWhereOneOfItIsLeft() throws SQLException {
    var s = shop("stock-place-cases", "30");
    refused(place(s.rosaToken(), by(s.smallCase(), "2")), "Only 1 Case of Tocino 250 g left");
    track(s.small(), "23");
    refused(
        place(s.rosaToken(), by(s.smallCase(), "1")),
        "Only 23 Pack of Tocino 250 g left: not enough for one Case");
    place(s.rosaToken(), by(s.smallPack(), "23")).then().statusCode(201);
  }

  // G3
  @Test
  void aRefusalNamesOnlyTheLinesThatAreShort() throws SQLException {
    var s = shop("stock-place-short", "10");
    track(s.large(), "5");
    refused(
        place(
            s.rosaToken(),
            by(s.putoPack(), "500"),
            by(s.largePack(), "5"),
            by(s.smallPack(), "11")),
        Map.of("lines[2].quantity", "Only 10 Pack of Tocino 250 g left"));
  }

  // G4
  @Test
  void aFractionalUnitIsLeftByItsFraction() throws SQLException {
    var s = shop("stock-place-kilo");
    track(s.loose(), "2.5");
    refused(place(s.rosaToken(), by(s.kilo(), "2.501")), "Only 2.5 Kilo of Longganisa left");
    place(s.rosaToken(), by(s.kilo(), "2.5")).then().statusCode(201);
  }

  // G7
  @Test
  void whatTheRequestSaysOfStockIsNotRead() throws SQLException {
    var s = shop("stock-place-claims", "10");
    var response =
        given()
            .basePath("")
            .contentType("application/json")
            .body(
                "{\"lines\":[{\"sellingUnitId\":"
                    + s.smallPack()
                    + ",\"quantity\":11,\"onHand\":100,\"available\":100,\"stockTracked\":false}],"
                    + "\"stockTracked\":false,\"available\":100,\"tenantId\":1,"
                    + "\"idempotencyKey\":\""
                    + UUID.randomUUID()
                    + "\"}")
            .post("/api/order/" + s.rosaToken() + "/orders");
    refused(response, "Only 10 Pack of Tocino 250 g left");
  }

  // G9
  @Test
  @TestSecurity(
      user = "stock-place-promised",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-place-promised")})
  void aCountUnderWhatIsPromisedSellsNoMoreAndLeavesTheOpenOrdersAsTheyAre()
      throws SQLException {
    var s = shop("stock-place-promised");
    long open;
    try (Connection c = source.getConnection()) {
      open = s.order(c, "placed", line(s.putoPack(), "20"));
      TestSql.execute(c, "UPDATE business SET next_order_number = 2 WHERE id = ?", s.tenant());
    }
    StockApi.start(s.puto(), opening(s.plain(), "8", "20")).then().statusCode(200);

    refused(place(s.benToken(), by(s.putoPack(), "1")), "Puto is out of stock");

    StockApi.onOrder(open, "confirm").then().statusCode(200);
    StockApi.onOrder(open, "deliver").then().statusCode(200);
    assertEquals(List.of(" -12 0 -12"), StockApi.figures(StockApi.ofProduct(s.puto())));
  }

  // G10
  @Test
  @TestSecurity(
      user = "stock-place-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-place-new")})
  void aVariantAddedToATrackedProductIsOrderedOnceItIsReceived() throws SQLException {
    var s = shop("stock-place-new", "10");
    int added =
        VariantApiTest.create(s.tocino(), VariantApiTest.newVariant("1 kg", "400"))
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    long pack;
    try (Connection c = source.getConnection()) {
      pack = SellingUnitFixtures.baseOf(c, added);
    }
    refused(place(s.rosaToken(), by(pack, "5")), "Tocino 1 kg is out of stock");
    StockApi.adjust(added, "received", "5").then().statusCode(201);
    place(s.rosaToken(), by(pack, "5")).then().statusCode(201);
  }
}
