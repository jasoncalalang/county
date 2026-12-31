package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Which branch an entry of the audit log is of (plan PI15, B-AU1 and B-LT3). */
@QuarkusTest
class BranchAuditApiTest {
  @Inject AgroalDataSource source;

  /** A shop with lots of tocino and a reorder point to set at both of its branches. */
  private record Two(PurchaseShop buys, long main, long cebu, long lotAtMain, long lotAtCebu) {
    StockShop shop() {
      return buys.shop();
    }

    String nameOf(Object branch) {
      if (branch == null) return "none";
      long id = ((Number) branch).longValue();
      return id == main ? "Main" : id == cebu ? "Cebu" : "another";
    }
  }

  private Two two;

  private void make(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var buys = PurchaseShop.make(c, subject);
      var s = buys.shop();
      long main = BranchFixtures.first(c, s.tenant());
      long cebu = BranchFixtures.cebu(c, s.tenant());
      for (long branch : new long[] {main, cebu})
        BranchFixtures.stock(c, branch, s.small(), "0");
      StockShop.lots(c, s.tocino());
      two =
          new Two(
              buys,
              main,
              cebu,
              StockShop.lotAt(c, BranchFixtures.level(c, main, s.small()), "A1", null, "5"),
              StockShop.lotAt(c, BranchFixtures.level(c, cebu, s.small()), "A1", null, "5"));
    }
  }


  /** The entries of the log, oldest first, as {@code "action branch"}. */
  private List<String> log() {
    List<Map<String, Object>> items =
        given().basePath("").get("/api/audit-log").then().statusCode(200).extract().path("items");
    var said =
        items.stream()
            .map(entry -> entry.get("action") + " " + two.nameOf(entry.get("branchId")))
            .toList();
    return said.reversed();
  }

  private static void sent(String method, String path, String body) {
    var answer = ClockFixtures.json().body(body).request(method, "/api/" + path);
    assertEquals(2, answer.statusCode() / 100, method + " " + path + ": " + answer.asString());
  }

  // B-AU1
  @Test
  @TestSecurity(
      user = "branch-audit-stock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-audit-stock")})
  void whatIsSetOfOneBranchesGoodsNamesTheBranch() throws SQLException {
    make("branch-audit-stock");
    long small = two.shop().small();
    StockApi.reorder(small, StockApi.at(two.main(), "{\"reorderPoint\":5}"))
        .then()
        .statusCode(200);
    StockApi.reorder(small, StockApi.at(two.cebu(), "{\"reorderPoint\":20}"))
        .then()
        .statusCode(200);
    LotApi.correct(two.lotAtMain(), "B7", null).then().statusCode(200);
    LotApi.correct(two.lotAtCebu(), "B7", null).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, two.cebu());
    }
    LotApi.correct(two.lotAtCebu(), "B8", null).then().statusCode(200);
    assertEquals(
        List.of(
            "reorder_point_changed Main",
            "reorder_point_changed Cebu",
            "lot_corrected Main",
            "lot_corrected Cebu",
            "lot_corrected Cebu"),
        log());
  }

  // B-AU1
  @Test
  @TestSecurity(
      user = "branch-audit-calendar",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-audit-calendar")})
  void aSaveOfTheCalendarNamesItsBranchAndOneOfTheSettingsOnlyAnotherThanTheFirst()
      throws SQLException {
    make("branch-audit-calendar");
    String calendar = "settings/delivery-calendar/";
    String day = calendar + "blackouts/" + BranchCalendarApiTest.inAMonth();
    for (String at : List.of("", "?branchId=" + two.cebu())) {
      sent("PUT", calendar + "cutoffs" + at, "{\"cutoffs\":[{\"day\":5,\"cutoff\":\"12:00\"}]}");
      sent("PUT", day + at, "{\"label\":\"Fiesta\"}");
      sent("DELETE", day + at, "");
      sent(
          "PUT",
          "settings" + at,
          "{\"name\":\"Shop\",\"cutoff\":\"13:00\",\"deliveryDays\":[1,3]}");
    }
    assertEquals(
        List.of(
            "day_cutoffs_changed Main",
            "delivery_blackout_set Main",
            "delivery_blackout_removed Main",
            "settings_changed none",
            "day_cutoffs_changed Cebu",
            "delivery_blackout_set Cebu",
            "delivery_blackout_removed Cebu",
            "settings_changed Cebu"),
        log());
  }

  // B-AU1
  @Test
  @TestSecurity(
      user = "branch-audit-moves",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-audit-moves")})
  void aMoveAndANewPurchaseOrderNameTheirBranchAndWhatIsDoneToTheOrderAfterDoesNot()
      throws SQLException {
    make("branch-audit-moves");
    BranchApi.move(two.shop().rosa(), two.cebu()).then().statusCode(200);
    long order =
        PurchaseApi.orderedId(
            PurchaseApi.with(
                PurchaseApi.order(two.buys().supplier(), two.buys().tenSacks()),
                "branchId",
                two.cebu()));
    PurchaseApi.closeOrder(order).then().statusCode(200);
    BranchApi.edit(two.cebu(), BranchApi.edited("Cebu City", "14:00", "[6,7]"))
        .then()
        .statusCode(200);
    assertEquals(
        List.of(
            "reseller_branch_changed Cebu",
            "purchase_order_created Cebu",
            "purchase_order_ordered none",
            "purchase_order_closed none",
            "branch_updated Cebu"),
        log());
  }
}
