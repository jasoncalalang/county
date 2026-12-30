package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.SellingUnitCatalogApiTest.list;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** An order above what is available is refused, naming its short lines (plan PI11, G1 to G10). */
@QuarkusTest
class StockPlacementApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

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

  private static Response send(String token, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/order/" + token + "/orders");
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

  /** A shop on 14 February 2027 with 20 of the 250 g, 4 of them expired and 6 promised. */
  private StockShop withFourExpired(String subject) throws SQLException {
    clock.pin(manila("2027-02-14T10:00:00"));
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      StockShop.fourOfTwentyGoodToTheThirteenth(c, s);
      TestSql.execute(c, "UPDATE business SET next_order_number = 2 WHERE id = ?", s.tenant());
      return s;
    }
  }

  // Plan PI12, AV3. The words are those of any shortage: nothing says what is expired.
  @Test
  void anOrderThatOnlyExpiredGoodsCouldFillIsRefusedInTheWordsOfAnyShortage()
      throws SQLException {
    var s = withFourExpired("stock-place-expired");
    refused(
        place(s.rosaToken(), by(s.smallPack(), "11")), "Only 10 Pack of Tocino 250 g left");
    place(s.rosaToken(), by(s.smallPack(), "10")).then().statusCode(201).body("number", is(2));
    refused(place(s.benToken(), by(s.smallPack(), "1")), "Tocino 250 g is out of stock");
  }

  // Plan PI12, AV3: a lot is good until midnight in Manila.
  @Test
  void theDayALotEndsItIsStillOrdered() throws SQLException {
    var s = withFourExpired("stock-place-last-day");
    clock.pin(manila("2027-02-13T23:59:00"));
    place(s.rosaToken(), by(s.smallPack(), "14")).then().statusCode(201);
  }

  // Plan PI12, AV3
  @Test
  void aVariantWithNothingButExpiredGoodsIsOutOfStock() throws SQLException {
    var s = shop("stock-place-all-expired", "0");
    clock.pin(manila("2027-02-14T10:00:00"));
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      StockShop.lot(c, s.small(), "B7", "2027-02-13", "50");
    }
    refused(place(s.rosaToken(), by(s.smallPack(), "1")), "Tocino 250 g is out of stock");
  }

  // G2
  @Test
  void theLinesOfAVariantAreCountedTogetherAndEachSaysWhatTheyNeed() throws SQLException {
    var s = shop("stock-place-together", "30");
    String message = "These lines need 31 Pack of Tocino 250 g; only 30 left";
    refused(
        place(s.rosaToken(), by(s.smallCase(), "1"), by(s.smallPack(), "7")),
        Map.of("lines[0].quantity", message, "lines[1].quantity", message));
    place(s.rosaToken(), by(s.smallCase(), "1"), by(s.smallPack(), "6")).then().statusCode(201);
  }

  // G2
  @Test
  void theLinesOfAVariantReadRightWhenOneIsLeft() throws SQLException {
    var s = shop("stock-place-together-one", "1");
    String message = "These lines need 25 Pack of Tocino 250 g; only 1 left";
    refused(
        place(s.rosaToken(), by(s.smallCase(), "1"), by(s.smallPack(), "1")),
        Map.of("lines[0].quantity", message, "lines[1].quantity", message));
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

  // G3
  @Test
  void thePriceListSaysNothingOfStock() throws SQLException {
    var s = shop("stock-place-list", "10");
    list(s.rosaToken())
        .body(
            "keySet()",
            containsInAnyOrder(
                "businessName",
                "resellerName",
                "deliveryDate",
                "cutoff",
                "orderingOpen",
                "opensAt",
                "closesAt",
                "products",
                "recentOrders"))
        .body("products.name", contains("Tocino", "Longganisa", "Puto"))
        .body(
            "products[0].keySet()",
            containsInAnyOrder(
                "id",
                "name",
                "unit",
                "fractional",
                "minOrderQuantity",
                "orderedQuantity",
                "sellingUnits"))
        .body(
            "products[0].sellingUnits[0].keySet()",
            containsInAnyOrder(
                "id", "variantId", "variantLabel", "unit", "fractional", "contains", "price"));
  }

  // G4
  @Test
  void aFractionalUnitIsLeftByItsFraction() throws SQLException {
    var s = shop("stock-place-kilo");
    track(s.loose(), "2.5");
    refused(place(s.rosaToken(), by(s.kilo(), "2.501")), "Only 2.5 Kilo of Longganisa left");
    place(s.rosaToken(), by(s.kilo(), "2.5")).then().statusCode(201);
  }

  /** Sets a column of the business or of a product. */
  private void set(String update, Object value, long id) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, update + " WHERE id = ?", value, id);
    }
  }

  // G5
  @Test
  void everyOtherRefusalComesBeforeStockAndShowsNoFigureOfIt() throws SQLException {
    var s = shop("stock-place-gates", "10");
    clock.pin(manila("2026-12-02T10:00:00"));
    String tooMuch = by(s.smallPack(), "11");
    set("UPDATE product SET min_order_quantity = ?", 5, s.puto());
    set("UPDATE business SET restricted_days = ARRAY[?::int]", 3, s.tenant());

    refused(
        place(s.rosaToken(), tooMuch, by(s.putoPack(), "0.5")),
        Map.of("lines[1].quantity", "Puto is sold by the Pack, so enter a whole number"));
    var closed = place(s.rosaToken(), tooMuch, by(s.putoPack(), "1"));
    refused(closed, Map.of());
    closed.then().body("detail", is("Ordering is closed"));

    set("UPDATE business SET restricted_days = ARRAY[?::int]", 4, s.tenant());
    refused(
        place(s.rosaToken(), tooMuch, by(s.putoPack(), "1")),
        Map.of(
            "lines[1].quantity",
            "Puto has a minimum of 5 Pack per delivery date; this order brings you to 1 Pack for"
                + " 2026-12-03"));
    refused(
        place(s.rosaToken(), tooMuch, by(s.putoPack(), "5")), "Only 10 Pack of Tocino 250 g left");
  }

  // G6
  @Test
  @TestSecurity(
      user = "stock-place-freed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-place-freed")})
  void aCancelledOrderNoLongerHoldsStockAndADeliveredOneTookIt() throws SQLException {
    var s = shop("stock-place-freed", "10");
    String six = by(s.smallPack(), "6");
    String fourLeft = "Only 4 Pack of Tocino 250 g left";
    long withdrawn = SellingUnitOrderingApiTest.placed(s.rosaToken(), six);
    refused(place(s.benToken(), six), fourLeft);
    given()
        .basePath("")
        .post("/api/order/" + s.rosaToken() + "/orders/" + withdrawn + "/cancel")
        .then()
        .statusCode(200);

    long cancelled = SellingUnitOrderingApiTest.placed(s.benToken(), six);
    refused(place(s.rosaToken(), six), fourLeft);
    StockApi.onOrder(cancelled, "cancel").then().statusCode(200);

    long delivered = SellingUnitOrderingApiTest.placed(s.rosaToken(), six);
    StockApi.onOrder(delivered, "confirm").then().statusCode(200);
    refused(place(s.benToken(), six), fourLeft);
    StockApi.onOrder(delivered, "deliver").then().statusCode(200);
    refused(place(s.benToken(), six), fourLeft);
    place(s.benToken(), by(s.smallPack(), "4")).then().statusCode(201);
  }

  // G7
  @Test
  void whatTheRequestSaysOfStockIsNotRead() throws SQLException {
    var s = shop("stock-place-claims", "10");
    String body =
        "{\"lines\":[{\"sellingUnitId\":"
            + s.smallPack()
            + ",\"quantity\":11,\"onHand\":100,\"available\":100,\"stockTracked\":false}],"
            + "\"stockTracked\":false,\"available\":100,\"tenantId\":1,"
            + "\"idempotencyKey\":\""
            + UUID.randomUUID()
            + "\"}";
    refused(send(s.rosaToken(), body), "Only 10 Pack of Tocino 250 g left");
  }

  // G8
  @Test
  void anOrderSentAgainIsAnsweredThoughNothingIsLeft() throws SQLException {
    var s = shop("stock-place-again", "10");
    String body = ConcurrentOrderingTest.body(s.tocino(), 10, UUID.randomUUID());
    int order = send(s.rosaToken(), body).then().statusCode(201).extract().path("id");
    refused(place(s.rosaToken(), by(s.smallPack(), "1")), "Tocino 250 g is out of stock");

    send(s.rosaToken(), body).then().statusCode(200).body("id", is(order));
    assertEquals(List.of("1 placed", "next 2"), orderBook(s));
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
