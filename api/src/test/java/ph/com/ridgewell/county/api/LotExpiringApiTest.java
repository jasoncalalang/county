package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What expires soon, what is expired, and what no lot says a date of (plan PI12, Q1 to Q3). */
@QuarkusTest
class LotExpiringApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinTheClock() {
    clock.pin(manila("2027-02-14T10:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static List<String> codes(String days) {
    return LotApi.expiring(days)
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList("items.code", String.class);
  }

  // Q1
  @Test
  @TestSecurity(
      user = "lot-expiring",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-expiring")})
  void theLotsThatAreExpiredOrWillBeWithinTheDaysComeSoonestFirst() throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-expiring");
      for (long variant : new long[] {s.small(), s.loose()}) StockShop.track(c, variant, "0");
      for (long product : new long[] {s.tocino(), s.longganisa()}) StockShop.lots(c, product);
      StockShop.lot(c, s.small(), "Undated", null, "2");
      StockShop.lot(c, s.small(), "In 90", "2027-05-15", "1");
      StockShop.lot(c, s.small(), "In 91", "2027-05-16", "1");
      StockShop.lot(c, s.small(), "In 60", "2027-04-15", "1");
      StockShop.lot(c, s.small(), "In 31", "2027-03-17", "1");
      StockShop.lot(c, s.small(), "In 30", "2027-03-16", "3");
      StockShop.lot(c, s.loose(), "In 7", "2027-02-21", "1.25");
      StockShop.lot(c, s.small(), "Empty", "2027-02-15", "0");
      StockShop.lot(c, s.small(), "Today", "2027-02-14", "6");
      StockShop.lot(c, s.large(), "Today too", "2027-02-14", "5");
      StockShop.lot(c, s.small(), "", "2027-02-13", "4");
    }
    var answer = LotApi.expiring("").then().statusCode(200).extract().response();
    answer
        .then()
        .body("days", is(30))
        .body("count", is(5))
        .body("items.code", contains("", "Today", "Today too", "In 7", "In 30"))
        .body("items.expired", contains(true, false, false, false, false))
        .body("items.daysLeft", contains(-1, 0, 0, 7, 30))
        .body("items.onHand", contains(is(4), is(6), is(5), is(1.25f), is(3)))
        .body(
            "items.productName", contains("Tocino", "Tocino", "Tocino", "Longganisa", "Tocino"))
        .body("items.variantLabel", contains("250 g", "250 g", "500 g", "", "250 g"))
        .body("items.unitName", contains("Pack", "Pack", "Pack", "Kilo", "Pack"))
        .body("items[3].productId", is((int) s.longganisa()))
        .body("items[3].variantId", is((int) s.loose()))
        .body("items[3].expiresOn", is("2027-02-21"))
        .body(
            "items[0].keySet()",
            containsInAnyOrder(
                "id",
                "variantId",
                "branchId",
                "code",
                "expiresOn",
                "onHand",
                "expired",
                "daysLeft",
                "productId",
                "productName",
                "variantLabel",
                "unitName",
                "createdAt"));
    assertEquals(List.of("", "Today", "Today too", "In 7"), codes("7"));
    assertEquals(
        List.of("", "Today", "Today too", "In 7", "In 30", "In 31", "In 60"), codes("60"));
    assertEquals(
        List.of("", "Today", "Today too", "In 7", "In 30", "In 31", "In 60", "In 90"),
        codes("90"));
  }

  // Q1
  @Test
  @TestSecurity(
      user = "lot-expiring-many",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-expiring-many")})
  void aHundredLotsAreShownAndAllAreCounted() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, "lot-expiring-many");
      StockShop.track(c, s.small(), "101");
      StockShop.lots(c, s.tocino());
      TestSql.execute(
          c,
          "INSERT INTO stock_lot(tenant_id,level_id,code,expires_on,on_hand,created_at) SELECT"
              + " tenant_id, id, 'L' || n, date '2027-02-20', 1, now() FROM stock_level,"
              + " generate_series(1, 101) n WHERE variant_id = ?",
          s.small());
    }
    LotApi.expiring("").then().statusCode(200).body("count", is(101)).body("items", hasSize(100));
  }

  // Q2
  @Test
  @TestSecurity(
      user = "lot-expiring-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-expiring-none")})
  void whatIsInNoLotIsListedForTheProductsTrackedByLot() throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-expiring-none");
      StockShop.track(c, s.small(), "4");
      StockShop.track(c, s.large(), "0");
      StockShop.track(c, s.loose(), "-1.25");
      StockShop.track(c, s.plain(), "5");
      for (long product : new long[] {s.tocino(), s.longganisa()}) StockShop.lots(c, product);
      StockShop.lot(c, s.small(), "A1", "2028-02-20", "3");
      StockShop.lot(c, s.large(), "A1", "2028-02-20", "3");
      StockShop.lot(c, s.loose(), "A1", "2028-02-20", "2");
    }
    LotApi.expiring("")
        .then()
        .statusCode(200)
        .body("count", is(0))
        .body("items", empty())
        .body("withoutLotCount", is(2))
        .body("withoutLot.id", contains((int) s.small(), (int) s.loose()))
        .body("withoutLot.withoutLot", contains(is(4), is(-1.25f)))
        .body("withoutLot.onHand", contains(is(7), is(0.75f)))
        .body("withoutLot.variantLabel", contains("250 g", ""));
    try (Connection c = source.getConnection()) {
      for (int i = 1; i <= 49; i++)
        StockShop.track(c, CatalogFixtures.variant(c, s.tocino(), i + " kg", "100"), "1");
    }
    LotApi.expiring("")
        .then()
        .statusCode(200)
        .body("withoutLotCount", is(51))
        .body("withoutLot", hasSize(50));
  }

  // Q2: the release before lots lets stock tracking stop while they are on (deploy/README.md).
  @Test
  @TestSecurity(
      user = "lot-expiring-untracked",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-expiring-untracked")})
  void whatIsInNoLotIsNotListedOnceStockIsNotTracked() throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-expiring-untracked");
      for (long variant : new long[] {s.small(), s.loose()}) StockShop.track(c, variant, "4");
      for (long product : new long[] {s.tocino(), s.longganisa()}) StockShop.lots(c, product);
      TestSql.execute(c, "UPDATE product SET stock_tracked = false WHERE id = ?", s.tocino());
    }
    LotApi.expiring("")
        .then()
        .statusCode(200)
        .body("withoutLotCount", is(1))
        .body("withoutLot.id", contains((int) s.loose()));
  }

  // Q3
  @Test
  @TestSecurity(
      user = "lot-expiring-days",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-expiring-days")})
  void onlyTheDaysOfTheChoiceAreTaken() throws SQLException {
    try (Connection c = source.getConnection()) {
      StockShop.make(c, "lot-expiring-days");
    }
    for (int days : new int[] {7, 30, 60, 90})
      LotApi.expiring("" + days).then().statusCode(200).body("days", is(days));
    for (String bad : new String[] {"0", "31", "-7", "abc", "", "07", "7.0", "99999999999999999999"})
      refused(given().basePath("").queryParam("days", bad).get("/api/lots/expiring"));
  }

  private static void refused(Response response) {
    response
        .then()
        .statusCode(422)
        .body("errors.size()", is(1))
        .body("errors.days", is("Use 7, 30, 60 or 90"));
  }

  // Plan PI15, B-LT1
  @Test
  @TestSecurity(
      user = "lot-expiring-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-expiring-branch")})
  void whatExpiresIsOfABranchOrOfEveryOpenOne() throws SQLException {
    int main;
    int cebu;
    long davao;
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, "lot-expiring-branch");
      main = (int) BranchFixtures.first(c, s.tenant());
      cebu = (int) BranchFixtures.cebu(c, s.tenant());
      davao = BranchFixtures.open(c, s.tenant(), List.of("Davao")).getFirst();
      for (long branch : new long[] {main, cebu, davao})
        BranchFixtures.stock(c, branch, s.small(), "3");
      StockShop.lots(c, s.tocino());
      StockShop.lotAt(c, BranchFixtures.level(c, main, s.small()), "M", "2027-02-20", "1");
      StockShop.lotAt(c, BranchFixtures.level(c, cebu, s.small()), "C", "2027-02-18", "2");
      StockShop.lotAt(c, BranchFixtures.level(c, davao, s.small()), "D", "2027-02-16", "4");
      BranchFixtures.close(c, davao);
    }
    LotApi.expiring("")
        .then()
        .statusCode(200)
        .body("count", is(2))
        .body("items.code", contains("C", "M"))
        .body("items.branchId", contains(cebu, main))
        .body("withoutLotCount", is(2))
        .body("withoutLot.branchId", contains(main, cebu));
    LotApi.expiring("30&branchId=" + cebu)
        .then()
        .statusCode(200)
        .body("count", is(1))
        .body("items.code", contains("C"))
        .body("withoutLotCount", is(1))
        .body("withoutLot.branchId", contains(cebu))
        .body("withoutLot.withoutLot", contains(3));
  }
}
