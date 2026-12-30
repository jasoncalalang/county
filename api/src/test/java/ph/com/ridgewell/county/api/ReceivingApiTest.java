package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PurchaseApi.order;
import static ph.com.ridgewell.county.api.PurchaseApi.receiving;
import static ph.com.ridgewell.county.api.PurchaseApi.toReceive;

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
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What is to come of a supplier, and the goods that came (plan PI14, V1 to C12). */
@QuarkusTest
class ReceivingApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinTheClock() {
    clock.pin(manila("2027-01-05T10:00:00"));
  }

  @AfterEach
  void releaseTheClock() {
    clock.release();
  }

  private PurchaseShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PurchaseShop.make(c, owner);
    }
  }

  /** The shop of an owner with this staff member. */
  private PurchaseShop shopOf(String staff) throws SQLException {
    var s = shop(staff + "-owner");
    try (Connection c = source.getConnection()) {
      TestOwners.addStaff(c, s.tenant(), staff);
    }
    return s;
  }

  /** A purchase order in this status that is expected on this day, or on none. */
  private static long expected(Connection c, PurchaseShop s, String status, String day)
      throws SQLException {
    long order =
        PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), status);
    PurchaseFixtures.expect(c, order, day);
    return order;
  }

  // V1
  @Test
  @TestSecurity(
      user = "receiving-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receiving-list")})
  void whatIsToComeIsListedByTheDayItIsExpectedAndThenByNumber() throws SQLException {
    var s = shopOf("receiving-list");
    receiving("").then().statusCode(200).body("items", hasSize(0)).body("nextCursor", nullValue());
    try (Connection c = source.getConnection()) {
      expected(c, s, "ordered", null);
      long second = expected(c, s, "ordered", "2027-01-12");
      expected(c, s, "ordered", "2027-01-08");
      expected(c, s, "ordered", "2027-01-12");
      expected(c, s, "ordered", null);
      for (String other : List.of("draft", "closed", "cancelled"))
        expected(c, s, other, "2027-01-09");
      PurchaseFixtures.receipt(
          c, PurchaseFixtures.lineOf(c, second), AuditRows.owner(c, s.tenant()), "4");
    }
    var all =
        receiving("")
            .then()
            .statusCode(200)
            .body("items.number", contains(3, 2, 4, 1, 5))
            .body(
                "items.expectedOn",
                contains("2027-01-08", "2027-01-12", "2027-01-12", null, null))
            .body("items.progress", contains("none", "partly", "none", "none", "none"))
            .body("items[0].supplierName", is("Acme"))
            .body("nextCursor", nullValue())
            .extract()
            .jsonPath();
    assertEquals(
        Set.of("id", "number", "supplierName", "expectedOn", "progress"),
        all.getMap("items[0]").keySet());
    for (int limit = 1; limit <= 4; limit++)
      assertEquals(List.of(3, 2, 4, 1, 5), walked(limit), "by " + limit);
  }

  /** The numbers of every page of this many, one after the other. */
  private static List<Integer> walked(int limit) {
    List<Integer> numbers = new java.util.ArrayList<>();
    String after = "";
    do {
      var page = receiving("limit=" + limit + after).then().statusCode(200).extract().jsonPath();
      numbers.addAll(page.getList("items.number", Integer.class));
      after = page.getString("nextCursor");
      if (after != null) after = "&after=" + after;
    } while (after != null);
    return numbers;
  }

  // V1
  @Test
  @TestSecurity(
      user = "receiving-list-long",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receiving-list-long")})
  void anOldOneThatStaysOpenHidesNoneOfTheOthers() throws SQLException {
    var s = shopOf("receiving-list-long");
    try (Connection c = source.getConnection()) {
      for (int i = 0; i < 51; i++) expected(c, s, "ordered", i < 26 ? "2027-01-12" : null);
    }
    var first =
        receiving("").then().statusCode(200).body("items", hasSize(50)).extract().jsonPath();
    receiving("after=" + first.getString("nextCursor"))
        .then()
        .statusCode(200)
        .body("items.number", contains(51))
        .body("nextCursor", nullValue());
  }

  // V1
  @Test
  @TestSecurity(
      user = "receiving-cursor",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receiving-cursor")})
  void noOtherListTakesACursorOfThisOneNorThisOneTheirs() throws SQLException {
    var s = shop("receiving-cursor");
    String undated;
    try (Connection c = source.getConnection()) {
      for (int i = 0; i < 2; i++) {
        expected(c, s, "ordered", null);
        RecipeShop.run(c, s.shop().small(), AuditRows.owner(c, s.tenant()), "5");
      }
      undated = next("/api/receiving");
      expected(c, s, "ordered", "2027-01-12");
    }
    String dated = next("/api/receiving");
    for (String other :
        List.of(
            "/api/resellers", "/api/production-runs", "/api/products", "/api/purchase-orders")) {
      refused("/api/receiving", next(other));
      refused(other, dated);
      refused(other, undated);
    }
    for (String own : List.of(dated, undated))
      page("/api/receiving", own).then().statusCode(200);
  }

  private static Response page(String path, String after) {
    return given().basePath("").queryParam("after", after).get(path);
  }

  private static String next(String path) {
    return given()
        .basePath("")
        .get(path + "?limit=1")
        .then()
        .statusCode(200)
        .body("nextCursor", notNullValue())
        .extract()
        .jsonPath()
        .getString("nextCursor");
  }

  private static void refused(String path, String after) {
    page(path, after).then().statusCode(422).body("errors", hasKey("after"));
  }

  /** What anyone who receives is shown of a purchase order that has a cost, a note and a contact. */
  private void whatIsShown(String me, PurchaseShop s) throws SQLException {
    long order;
    long flour;
    long tocino;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.shop().small(), "0");
      StockShop.lots(c, s.shop().tocino());
      TestSql.execute(
          c,
          "UPDATE supplier SET contact_name = 'Maria', mobile = '+639175550101', email ="
              + " 'orders@acme.example', address = '12 Mabini St', note = 'Calls' WHERE id = ?",
          s.supplier());
      order = PurchaseFixtures.empty(c, s.tenant(), s.supplier(), "ordered");
      PurchaseFixtures.expect(c, order, "2027-01-12");
      TestSql.execute(
          c, "UPDATE purchase_order SET note = 'At 1,250 each' WHERE id = ?", order);
      flour = PurchaseFixtures.line(c, order, s.flour().variant(), s.sack(), 25, "10");
      tocino = PurchaseFixtures.line(c, order, s.shop().small(), s.crate(), 24, "2");
      TestSql.execute(
          c,
          "UPDATE app_user SET display_name = 'Ana' WHERE id = (SELECT user_id FROM"
              + " external_identity WHERE subject = ?)",
          me);
      long actor =
          TestSql.id(
              TestSql.one(
                  c, "SELECT user_id AS id FROM external_identity WHERE subject = ?", me));
      PurchaseFixtures.receipt(c, flour, actor, "100.5");
    }
    var shown =
        toReceive(order)
            .then()
            .statusCode(200)
            .body("id", is((int) order))
            .body("number", is(1))
            .body("status", is("ordered"))
            .body("supplierName", is("Acme"))
            .body("expectedOn", is("2027-01-12"))
            .body("progress", is("partly"))
            .body("lines.id", contains((int) flour, (int) tocino))
            .body("lines.variantId", contains((int) s.flour().variant(), (int) s.shop().small()))
            .body("lines.productId", contains((int) s.flour().product(), (int) s.shop().tocino()))
            .body("lines.productName", contains("Flour", "Tocino"))
            .body("lines.variantLabel", contains("", "250 g"))
            .body("lines.unitName", contains("Sack", "Case"))
            .body("lines.contains", contains(25, 24))
            .body("lines.baseUnitName", contains("Kilo", "Pack"))
            .body("lines.baseFractional", contains(true, false))
            .body("lines.ordered", contains(250, 48))
            .body("lines.received", contains(100.5f, 0))
            .body("lines.outstanding", contains(149.5f, 48))
            .body("lines.tracked", contains(false, true))
            .body("lines.lotsTracked", contains(false, true))
            .body("receipts", hasSize(1))
            .body("receipts[0].at", is("2027-01-05T02:00:00Z"))
            .body("receipts[0].reference", is("DR 1042"))
            .body("receipts[0].actorName", is("Ana"))
            .body("receipts[0].actorRole", is(me.contains("staff") ? "staff" : "owner"))
            .body("receipts[0].lines.lineId", contains((int) flour))
            .body("receipts[0].lines.baseQuantity", contains(100.5f))
            .body("receipts[0].lines.lotCode", contains(""))
            .body("receipts[0].lines[0].expiresOn", nullValue())
            .extract()
            .jsonPath();
    assertEquals(
        Set.of(
            "id", "number", "status", "supplierName", "expectedOn", "progress", "lines",
            "receipts"),
        shown.getMap("").keySet());
    assertEquals(
        Set.of(
            "id", "variantId", "productId", "productName", "variantLabel", "unitName", "contains",
            "baseUnitName", "baseFractional", "ordered", "received", "outstanding", "tracked",
            "lotsTracked"),
        shown.getMap("lines[0]").keySet());
    assertEquals(
        Set.of("id", "at", "reference", "actorName", "actorRole", "lines"),
        shown.getMap("receipts[0]").keySet());
    assertEquals(
        Set.of("lineId", "baseQuantity", "lotCode", "expiresOn"),
        shown.getMap("receipts[0].lines[0]").keySet());
  }

  // V2
  @Test
  @TestSecurity(
      user = "receiving-one-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receiving-one-staff")})
  void staffAreShownWhatIsToComeAndNothingOfWhatItCosts() throws SQLException {
    whatIsShown("receiving-one-staff", shopOf("receiving-one-staff"));
  }

  // V2
  @Test
  @TestSecurity(
      user = "receiving-one",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receiving-one")})
  void theOwnerIsShownTheSameHere() throws SQLException {
    whatIsShown("receiving-one", shop("receiving-one"));
  }

  // V2
  @Test
  @TestSecurity(
      user = "receiving-not-ordered",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receiving-not-ordered")})
  void aDraftAndACancelledOneAreNotFound() throws SQLException {
    var s = shop("receiving-not-ordered");
    long draft = PurchaseApi.orderId(order(s.supplier(), s.tenSacks()));
    toReceive(draft).then().statusCode(404).body("detail", is("Not found"));
    PurchaseApi.placeOrder(draft, 1).then().statusCode(200);
    toReceive(draft).then().statusCode(200).body("progress", is("none"));
    PurchaseApi.cancelOrder(draft).then().statusCode(200);
    toReceive(draft).then().statusCode(404).body("detail", is("Not found"));
    toReceive(Long.MAX_VALUE).then().statusCode(404).body("detail", is("Not found"));
  }

  // V3
  @Test
  @TestSecurity(
      user = "receiving-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receiving-closed")})
  void oneThatWasClosedIsStillReadAndNoLongerListed() throws SQLException {
    var s = shop("receiving-closed");
    long ordered = PurchaseApi.orderedId(order(s.supplier(), s.tenSacks()));
    receiving("").then().body("items.id", contains((int) ordered));
    PurchaseApi.closeOrder(ordered).then().statusCode(200);
    toReceive(ordered)
        .then()
        .statusCode(200)
        .body("status", is("closed"))
        .body("lines.outstanding", contains(250))
        .body("receipts", hasSize(0));
    receiving("").then().body("items", hasSize(0));
  }
}
