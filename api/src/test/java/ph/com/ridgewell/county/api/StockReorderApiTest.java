package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.StockApi.reorderAt;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** The point at which the owner orders a variant again (plan PI11, P1 and P2). */
@QuarkusTest
class StockReorderApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop with 40 of the 250 g on hand and 2.5 kg of the longganisa; puto is not tracked. */
  private StockShop shop(String ownerSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, ownerSubject);
      StockShop.track(c, shop.small(), "40");
      StockShop.track(c, shop.loose(), "2.5");
      return shop;
    }
  }

  // P1
  @Test
  @TestSecurity(
      user = "stock-reorder",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-reorder")})
  void aReorderPointIsSetChangedAndCleared() throws SQLException {
    var s = shop("stock-reorder");
    StockApi.list("").then().statusCode(200).body("items.reorderPoint", everyItem(nullValue()));
    reorderAt(s.small(), "50")
        .then()
        .statusCode(200)
        .body("id", is((int) s.small()))
        .body("onHand", is(40))
        .body("reorderPoint", is(50));
    reorderAt(s.small(), "0").then().statusCode(200).body("reorderPoint", is(0));
    reorderAt(s.loose(), "1.25").then().statusCode(200).body("reorderPoint", is(1.25f));
    StockApi.list("")
        .then()
        .statusCode(200)
        .body("items.reorderPoint", contains(is(0), nullValue(), is(1.25f)));
    reorderAt(s.small(), "null").then().statusCode(200).body("reorderPoint", nullValue());
    StockApi.ofProduct(s.tocino())
        .then()
        .statusCode(200)
        .body("variants.reorderPoint", contains(nullValue(), nullValue()));
    try (Connection c = source.getConnection()) {
      assertEquals(java.util.List.of(), StockShop.movements(c, s.small()));
    }
  }

  // P1. The body is the whole of the point, so one that leaves it out has none.
  @Test
  @TestSecurity(
      user = "stock-reorder-left-out",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-reorder-left-out")})
  void aBodyThatLeavesTheReorderPointOutClearsItAsNullDoes() throws SQLException {
    var s = shop("stock-reorder-left-out");
    reorderAt(s.small(), "7").then().statusCode(200).body("reorderPoint", is(7));
    given()
        .basePath("")
        .contentType("application/json")
        .body("{}")
        .put("/api/stock/" + s.small() + "/reorder-point")
        .then()
        .statusCode(200)
        .body("reorderPoint", nullValue());
  }

  // P1, T16
  @Test
  @TestSecurity(
      user = "stock-reorder-zero",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-reorder-zero")})
  void aZeroTypedWithAHugeExponentIsAReorderPointOfNothing() throws SQLException {
    var s = shop("stock-reorder-zero");
    reorderAt(s.small(), "0e-100000").then().statusCode(200).body("reorderPoint", is(0));
    StockApi.list("").then().statusCode(200).body("items[0].reorderPoint", is(0));
  }

  // P1
  @Test
  @TestSecurity(
      user = "stock-reorder-untracked",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-reorder-untracked")})
  void anUntrackedProductHasNoReorderPoint() throws SQLException {
    var s = shop("stock-reorder-untracked");
    for (String point : java.util.List.of("5", "null"))
      reorderAt(s.plain(), point)
          .then()
          .statusCode(409)
          .body("detail", is("Stock is not tracked for this product"));
  }

  // Plan PI12, AV2: 10 are available once 4 of the 20 are expired, and 14 the day before.
  @Test
  @TestSecurity(
      user = "stock-reorder-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-reorder-expired")})
  void whatExpiresMakesAVariantLowWithNothingMoved() throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "stock-reorder-expired");
      StockShop.fourOfTwentyGoodToTheThirteenth(c, s);
    }
    clock.pin(manila("2027-02-13T23:59:00"));
    reorderAt(s.small(), "10").then().statusCode(200).body("low", is(false));
    reorderAt(s.large(), "4").then().statusCode(200).body("low", is(false));
    StockApi.list("?low=true").then().statusCode(200).body("items", empty());

    clock.pin(manila("2027-02-14T00:00:00"));
    StockApi.list("").then().statusCode(200).body("items.low", contains(true, false));
    StockApi.list("?low=true").then().statusCode(200).body("items.id", contains((int) s.small()));
    LotApi.receive(s.small(), "received", "1", "A1", "2027-02-20")
        .then()
        .statusCode(201)
        .body("level.low", is(false));
    StockApi.list("?low=true").then().statusCode(200).body("items", empty());
  }

  // P2
  @Test
  @TestSecurity(
      user = "stock-reorder-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-reorder-refused")})
  void aReorderPointOutOfItsBoundsIsRefused() throws SQLException {
    var s = shop("stock-reorder-refused");
    reorderAt(s.small(), "7").then().statusCode(200);
    String[][] points = {
      {"-1", "Use 0 or more"},
      {"1.5", "Use a whole number"},
      {"1.0001", "Use up to 3 decimal places"},
      {"10000000", "Use at most 9999999.999"},
      {"1e400", "Use at most 9999999.999"}
    };
    for (String[] row : points)
      reorderAt(s.small(), row[0])
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("reorderPoint"))
          .body("errors.reorderPoint", is(row[1]));
    StockApi.list("").then().body("items[0].reorderPoint", is(7));
  }

  // Plan PI15, A-K1
  @Test
  @TestSecurity(
      user = "stock-reorder-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-reorder-branch")})
  void aReorderPointIsSetAtTheBranchNamedAndAtTheFirstWhenNoneIs() throws SQLException {
    var s = shop("stock-reorder-branch");
    long main;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
    }
    StockApi.reorder(s.small(), StockApi.at(main, "{\"reorderPoint\":50}"))
        .then()
        .statusCode(200)
        .body("branchId", is((int) main))
        .body("reorderPoint", is(50));
    reorderAt(s.small(), "20")
        .then()
        .statusCode(200)
        .body("branchId", is((int) main))
        .body("reorderPoint", is(20));
  }
}
