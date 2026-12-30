package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.StockShop.line;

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
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** The lots of one business, the owner and the staff of another, and a reseller (plan PI12, I1, I2, Z2, RS2). */
@QuarkusTest
class LotIsolationTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop whose tocino is tracked by lot, with 10 of its 250 g in a lot, and an order of Rosa's. */
  private record Lots(StockShop shop, long lot, long delivered) {}

  private Lots shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, subject);
      StockShop.track(c, shop.small(), "4");
      StockShop.lots(c, shop.tocino());
      return new Lots(
          shop,
          StockShop.lot(c, shop.small(), "A1", "2027-02-20", "10"),
          shop.order(c, "delivered", line(shop.smallPack(), "1")));
    }
  }

  private Lots another() throws SQLException {
    return shop("lot-iso-other-" + UUID.randomUUID());
  }

  private List<Object> stored(Lots of) throws SQLException {
    try (Connection c = source.getConnection()) {
      return of.shop().stored(c);
    }
  }

  private static void notFound(Response response) {
    response.then().statusCode(404).body("detail", is("Not found"));
  }

  @Test
  @TestSecurity(
      user = "lot-iso-switch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-iso-switch")})
  void theLotsOfAnotherBusinessesProductAreNotTurnedOnOrOff() throws SQLException {
    var b = shop("lot-iso-switch").shop();
    var a = another();
    try (Connection c = source.getConnection()) {
      for (StockShop each : List.of(a.shop(), b)) StockShop.track(c, each.plain(), "5");
    }
    var ofA = stored(a);
    for (long product : new long[] {a.shop().puto(), Long.MAX_VALUE})
      notFound(LotApi.start(product));
    for (long product : new long[] {a.shop().tocino(), Long.MAX_VALUE})
      notFound(LotApi.stop(product));
    assertEquals(ofA, stored(a));
    LotApi.start(b.puto()).then().statusCode(200);
    LotApi.stop(b.puto()).then().statusCode(200);
    assertEquals(ofA, stored(a));
  }

  @Test
  @TestSecurity(
      user = "lot-iso-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-iso-list")})
  void theLotsOfAnotherBusinessesVariantAreNotReadOrAddedTo() throws SQLException {
    var b = shop("lot-iso-list");
    var a = another();
    var ofA = stored(a);
    var ofB = stored(b);
    for (long variant : new long[] {a.shop().small(), Long.MAX_VALUE}) {
      notFound(LotApi.list(variant));
      notFound(LotApi.receive(variant, "received", "5", "A1", "2027-02-20"));
      notFound(LotApi.sort(variant, "2", "A1", "2027-02-20"));
    }
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    LotApi.receive(b.shop().small(), "received", "5", "A1", "2027-02-20").then().statusCode(201);
    LotApi.sort(b.shop().small(), "2", "A1", "2027-02-20").then().statusCode(201);
    assertEquals(List.of("A1 2027-02-20 17"), LotApi.lots(b.shop().small()));
    assertEquals(ofA, stored(a));
  }

  // A lot leads to its variant by itself: this tenant's to this tenant's level only.
  @Test
  @TestSecurity(
      user = "lot-iso-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-iso-lot")})
  void aLotOfAnotherBusinessIsNotReadOrChanged() throws SQLException {
    var b = shop("lot-iso-lot");
    var a = another();
    var ofA = stored(a);
    var ofB = stored(b);
    for (long lot : new long[] {a.lot(), Long.MAX_VALUE}) {
      notFound(LotApi.lot(lot));
      notFound(LotApi.movements(lot, ""));
      notFound(LotApi.correct(lot, "A2", "2027-02-20"));
      notFound(LotApi.remove(lot, "lost", "1"));
      notFound(LotApi.count(lot, "9", "10"));
    }
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    LotApi.lot(b.lot()).then().statusCode(200).body("id", is((int) b.lot()));
    LotApi.movements(b.lot(), "").then().statusCode(200).body("items.reason", contains("received"));
    LotApi.correct(b.lot(), "A2", "2027-02-20").then().statusCode(200);
    LotApi.remove(b.lot(), "lost", "1")
        .then()
        .statusCode(201)
        .body("level.id", is((int) b.shop().small()));
    LotApi.count(b.lot(), "8", "9")
        .then()
        .statusCode(201)
        .body("level.id", is((int) b.shop().small()));
    assertEquals(ofA, stored(a));
  }

  @Test
  @TestSecurity(
      user = "lot-iso-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-iso-order")})
  void theLotsOfAnotherBusinessesOrderAreNotRead() throws SQLException {
    var b = shop("lot-iso-order");
    var a = another();
    for (long order : new long[] {a.delivered(), Long.MAX_VALUE}) notFound(LotApi.ofOrder(order));
    LotApi.ofOrder(b.delivered()).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "lot-iso-expiring",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-iso-expiring")})
  void whatExpiresIsOfTheCallersBusinessOnly() throws SQLException {
    var b = shop("lot-iso-expiring");
    another();
    clock.pin(manila("2027-02-14T10:00:00"));
    LotApi.expiring("")
        .then()
        .statusCode(200)
        .body("count", is(1))
        .body("items.id", contains((int) b.lot()))
        .body("withoutLotCount", is(1))
        .body("withoutLot.id", contains((int) b.shop().small()));
  }

  /** The operations of lots, each with a body it would take from a member. */
  private static List<Response> calls(Lots of, String bearer) {
    Supplier<RequestSpecification> as =
        () ->
            given()
                .basePath("")
                .contentType("application/json")
                .header("Authorization", "Bearer " + bearer);
    String product = "/api/products/" + of.shop().tocino() + "/lot-tracking/";
    String stock = "/api/stock/" + of.shop().small();
    String variant = stock + "/lots";
    String lot = "/api/lots/" + of.lot();
    var key = UUID.randomUUID();
    return List.of(
        as.get().post(product + "start"),
        as.get().post(product + "stop"),
        as.get().get(variant),
        as.get()
            .body(LotApi.receipt("received", "5", "A1", "2027-02-20", null, key))
            .post(variant),
        as.get()
            .body(LotApi.sorting("2", "A1", "2027-02-20", null, key))
            .post(stock + "/sorts"),
        as.get().get("/api/orders/" + of.delivered() + "/lots"),
        as.get().get("/api/lots/expiring"),
        as.get().get(lot),
        as.get().body(LotApi.identity("A2", null)).put(lot),
        as.get().get(lot + "/movements"),
        as.get().body(StockApi.adjustment("lost", "1", null, key)).post(lot + "/removals"),
        as.get().body(StockApi.counted("9", "10", null, key)).post(lot + "/counts"));
  }

  // Z2
  @Test
  void aResellersLinkTokenAsTheBearerIsUnauthorizedForTheLotsOfItsOwnShop() throws SQLException {
    var a = another();
    var ofA = stored(a);
    for (var response : calls(a, a.shop().rosaToken())) response.then().statusCode(401);
    assertEquals(ofA, stored(a));
  }
}
