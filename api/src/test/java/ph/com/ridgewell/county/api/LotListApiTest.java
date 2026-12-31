package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static ph.com.ridgewell.county.TestClock.manila;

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

/** The lots of a variant as the business reads them (plan PI12, S2). */
@QuarkusTest
class LotListApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  // S2
  @Test
  @TestSecurity(
      user = "lot-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-list")})
  void theLotsWithStockComeByTheirDateWithHowLongTheyAreGood() throws SQLException {
    StockShop s;
    long undated;
    long later;
    long latest;
    long expired;
    long today;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-list");
      StockShop.track(c, s.small(), "4");
      undated = StockShop.lot(c, s.small(), "A1", null, "2");
      later = StockShop.lot(c, s.small(), "B7", "2027-02-20", "3");
      expired = StockShop.lot(c, s.small(), "", "2027-02-13", "1");
      latest = StockShop.lot(c, s.small(), "C2", "2027-02-20", "5");
      today = StockShop.lot(c, s.small(), "D4", "2027-02-14", "6");
      StockShop.lot(c, s.small(), "Empty", "2027-02-15", "0");
      StockShop.lot(c, s.large(), "Other", "2027-02-15", "7");
    }
    clock.pin(manila("2027-02-14T10:00:00"));
    LotApi.list(s.small())
        .then()
        .statusCode(200)
        .body(
            "items.id",
            contains((int) expired, (int) today, (int) later, (int) latest, (int) undated))
        .body("items.variantId", everyItem(is((int) s.small())))
        .body("items.code", contains("", "D4", "B7", "C2", "A1"))
        .body(
            "items.expiresOn",
            contains(
                is("2027-02-13"),
                is("2027-02-14"),
                is("2027-02-20"),
                is("2027-02-20"),
                nullValue()))
        .body("items.onHand", contains(1, 6, 3, 5, 2))
        .body("items.expired", contains(true, false, false, false, false))
        .body("items.daysLeft", contains(is(-1), is(0), is(6), is(6), nullValue()))
        .body(
            "items[0].keySet()",
            containsInAnyOrder(
                "id", "variantId", "branchId", "code", "expiresOn", "onHand", "expired", "daysLeft"));

    // The day changes at midnight in Manila, 16:00 the day before in UTC.
    clock.pin(manila("2027-02-13T23:59:00"));
    LotApi.list(s.small()).then().body("items[0].expired", is(false)).body("items[0].daysLeft", is(0));
    clock.pin(manila("2027-02-14T00:00:00"));
    LotApi.list(s.small()).then().body("items[0].expired", is(true));
    LotApi.list(s.plain()).then().statusCode(200).body("items", empty());
  }

  // Plan PI15, A-K1
  @Test
  @TestSecurity(
      user = "lot-list-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-list-branch")})
  void aLotSaysWhichBranchItIsAt() throws SQLException {
    StockShop s;
    long main;
    long lot;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-list-branch");
      main = BranchFixtures.first(c, s.tenant());
      StockShop.track(c, s.small(), "4");
      StockShop.lots(c, s.tocino());
      lot = StockShop.lot(c, s.small(), "A1", "2027-02-20", "2");
    }
    clock.pin(manila("2027-02-14T10:00:00"));
    LotApi.list(s.small()).then().statusCode(200).body("items.branchId", contains((int) main));
    LotApi.lot(lot).then().statusCode(200).body("branchId", is((int) main));
    LotApi.movements(lot, "").then().statusCode(200).body("items.branchId", contains((int) main));
    LotApi.correct(lot, "A2", null).then().statusCode(200).body("branchId", is((int) main));
    LotApi.correct(lot, "A2", "2027-02-20").then().statusCode(200);
    LotApi.expiring("")
        .then()
        .statusCode(200)
        .body("items.branchId", contains((int) main))
        .body("withoutLot.branchId", contains((int) main));
    LotApi.count(lot, "1", "2")
        .then()
        .statusCode(201)
        .body("level.branchId", is((int) main))
        .body("lot.branchId", is((int) main))
        .body("movement.branchId", is((int) main));
  }
}
