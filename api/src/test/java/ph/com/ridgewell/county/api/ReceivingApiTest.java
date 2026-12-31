package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PurchaseApi.came;
import static ph.com.ridgewell.county.api.PurchaseApi.order;
import static ph.com.ridgewell.county.api.PurchaseApi.receipt;
import static ph.com.ridgewell.county.api.PurchaseApi.receive;
import static ph.com.ridgewell.county.api.PurchaseApi.receiving;
import static ph.com.ridgewell.county.api.PurchaseApi.toReceive;
import static ph.com.ridgewell.county.api.PurchaseApi.with;
import static ph.com.ridgewell.county.api.PurchaseApi.without;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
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
        Set.of("id", "number", "branchId", "supplierName", "expectedOn", "progress"),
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
            "id", "number", "branchId", "status", "supplierName", "expectedOn", "progress",
            "lines", "receipts"),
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

  private List<Object> stored(PurchaseShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  /** An ordered purchase order of 10 Sack of 25 Kilo of Flour, which is tracked; the only line. */
  private long flourToCome(PurchaseShop s, String onHand) throws SQLException {
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.flour().variant(), onHand);
      long order = PurchaseFixtures.empty(c, s.tenant(), s.supplier(), "ordered");
      return PurchaseFixtures.line(c, order, s.flour().variant(), s.sack(), 25, "10");
    }
  }

  private long orderOf(long line) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.id(
          TestSql.one(c, "SELECT po_id AS id FROM purchase_order_line WHERE id = ?", line));
    }
  }

  private void onHand(long variant, String expected) throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          0,
          new BigDecimal(expected)
              .compareTo(
                  (BigDecimal)
                      TestSql.one(
                              c, "SELECT on_hand FROM stock_level WHERE variant_id = ?", variant)
                          .get("on_hand")));
    }
  }

  // C1
  @Test
  @TestSecurity(
      user = "receive-part",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-part")})
  void staffReceivePartOfWhatWasOrderedIntoStock() throws SQLException {
    var s = shopOf("receive-part");
    long line = flourToCome(s, "12.5");
    long order = orderOf(line);
    var body = with(receipt(came(line, "100", "0")), "reference", "  DR 2001 ");
    var after =
        receive(order, body)
            .then()
            .statusCode(201)
            .body("id", is((int) order))
            .body("status", is("ordered"))
            .body("progress", is("partly"))
            .body("lines.ordered", contains(250))
            .body("lines.received", contains(100))
            .body("lines.outstanding", contains(150))
            .body("receipts", hasSize(1))
            .body("receipts[0].reference", is("DR 2001"))
            .body("receipts[0].at", is("2027-01-05T02:00:00Z"))
            .body("receipts[0].actorRole", is("staff"))
            .body("receipts[0].lines.lineId", contains((int) line))
            .body("receipts[0].lines.baseQuantity", contains(100))
            .extract();
    assertEquals(after.asString(), toReceive(order).asString());
    onHand(s.flour().variant(), "112.5");
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("received 100 112.5"), StockShop.movements(c, s.flour().variant()));
      var movement =
          TestSql.one(
              c,
              "SELECT m.purchase_receipt_id, m.at, e.subject, m.note, m.lot_id, m.idempotency_key"
                  + " FROM stock_movement m JOIN external_identity e ON e.user_id ="
                  + " m.actor_user_id WHERE m.variant_id = ?",
              s.flour().variant());
      assertEquals(after.jsonPath().getLong("receipts[0].id"), movement.get("purchase_receipt_id"));
      assertEquals("receive-part", movement.get("subject"));
      assertEquals("", movement.get("note"));
      assertNull(movement.get("lot_id"));
      assertNull(movement.get("idempotency_key"));
      assertEquals(List.of(), AuditRows.entries(c, s.tenant()));
    }
    receiving("").then().body("items.progress", contains("partly"));
  }

  // C1: a second delivery of the same purchase order, and no reference
  @Test
  @TestSecurity(
      user = "receive-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-again")})
  void whatComesLaterIsAnotherReceipt() throws SQLException {
    var s = shop("receive-again");
    long line = flourToCome(s, "0");
    long order = orderOf(line);
    receive(order, receipt(came(line, "100", "0"))).then().statusCode(201);
    clock.pin(manila("2027-01-06T09:30:00"));
    receive(order, without(receipt(came(line, "62.5", "100")), "reference"))
        .then()
        .statusCode(201)
        .body("lines.received", contains(162.5f))
        .body("lines.outstanding", contains(87.5f))
        .body("receipts.reference", contains("DR 1042", ""))
        .body("receipts.at", contains("2027-01-05T02:00:00Z", "2027-01-06T01:30:00Z"))
        .body("receipts.actorRole", contains("owner", "owner"));
    onHand(s.flour().variant(), "162.5");
  }

  /** Refused on this field alone, in words that do not repeat what was sent in it. */
  private static void refused(long order, Map<String, Object> body, String field, Object sent) {
    String answer =
        receive(order, body)
            .then()
            .statusCode(422)
            .body("errors.keySet()", contains(field))
            .extract()
            .asString();
    // What is shorter may be in the words of any answer.
    if (sent != null && sent.toString().length() > 3)
      assertFalse(answer.contains(sent.toString()), "the answer repeats what was in " + field);
  }

  // C7
  @Test
  @TestSecurity(
      user = "receive-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-refused")})
  void whatAReceiptMayNotHoldIsRefusedOnItsFieldAndWritesNothing() throws SQLException {
    var s = shop("receive-refused");
    long line = flourToCome(s, "0");
    long order = orderOf(line);
    long pieces;
    try (Connection c = source.getConnection()) {
      pieces = PurchaseFixtures.line(c, order, s.shop().small(), s.crate(), 24, "2");
    }
    var good = receipt(came(line, "100", "0"));
    var before = stored(s);
    refused(order, without(good, "idempotencyKey"), "idempotencyKey", null);
    refused(order, with(good, "reference", "7".repeat(41)), "reference", "7".repeat(41));
    refused(order, without(good, "lines"), "lines", null);
    refused(order, with(good, "lines", List.of()), "lines", null);
    refused(
        order,
        with(good, "lines", java.util.Collections.nCopies(101, came(line, "1", "0"))),
        "lines",
        null);
    for (Object id : new Object[] {null, 0, -7777})
      refused(
          order,
          with(good, "lines", List.of(with(came(line, "1", "0"), "lineId", id))),
          "lines[0].lineId",
          id);
    for (Object quantity :
        new Object[] {
          null, 0, -4321, new BigDecimal("0.0001"), new BigDecimal("1.2345"),
          new BigDecimal("10000000"), new BigDecimal("1e400"), new BigDecimal("1e-50000")
        })
      refused(
          order,
          with(good, "lines", List.of(with(came(line, "1", "0"), "baseQuantity", quantity))),
          "lines[0].baseQuantity",
          quantity);
    refused(
        order, receipt(came(line, "1", "0"), came(pieces, "2.875", "0")),
        "lines[1].baseQuantity", "2.875");
    for (Object expected :
        new Object[] {
          null, -4321, new BigDecimal("1.2345"), new BigDecimal("10000000"),
          new BigDecimal("1e400")
        })
      refused(
          order,
          with(good, "lines", List.of(with(came(line, "1", "0"), "expectedReceived", expected))),
          "lines[0].expectedReceived",
          expected);
    refused(
        order,
        receipt(came(line, "1", "0"), came(pieces, "2", "0"), came(line, "3", "0")),
        "lines[2].lineId",
        null);
    assertEquals(before, stored(s));
    receive(order, with(good, "reference", "7".repeat(40))).then().statusCode(201);
  }

  // C7
  @Test
  @TestSecurity(
      user = "receive-too-much",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-too-much")})
  void noMoreIsReceivedThanMayBeOnHand() throws SQLException {
    var s = shop("receive-too-much");
    long flour = flourToCome(s, "9999900");
    long order = orderOf(flour);
    long pieces;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.shop().small(), "0");
      pieces = PurchaseFixtures.line(c, order, s.shop().small(), s.crate(), 24, "2");
    }
    var before = stored(s);
    refused(
        order, receipt(came(pieces, "24", "0"), came(flour, "100", "0")),
        "lines[1].baseQuantity", null);
    assertEquals(before, stored(s));
    receive(order, receipt(came(pieces, "24", "0"), came(flour, "99.999", "0")))
        .then()
        .statusCode(201);
    onHand(s.flour().variant(), "9999999.999");
  }

  // C9
  @Test
  @TestSecurity(
      user = "receive-not-ordered",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-not-ordered")})
  void onlyWhatIsOrderedIsReceived() throws SQLException {
    var s = shop("receive-not-ordered");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.flour().variant(), "0");
    }
    for (String status : List.of("draft", "closed", "cancelled")) {
      long order;
      long line;
      try (Connection c = source.getConnection()) {
        order =
            PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), status);
        line = PurchaseFixtures.lineOf(c, order);
      }
      var before = stored(s);
      receive(order, receipt(came(line, "4", "0")))
          .then()
          .statusCode(409)
          .body("detail", is("This purchase order is now " + status));
      assertEquals(before, stored(s));
    }
  }

  // C11
  @Test
  @TestSecurity(
      user = "receive-other-line",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-other-line")})
  void aLineOfAnotherPurchaseOrderIsNotFound() throws SQLException {
    var s = shop("receive-other-line");
    long line = flourToCome(s, "0");
    long other = flourToCome(s, "0");
    var before = stored(s);
    for (var body :
        List.of(
            receipt(came(other, "4", "0")),
            receipt(came(line, "4", "0"), came(other, "4", "0")),
            receipt(came(Long.MAX_VALUE, "4", "0"))))
      receive(orderOf(line), body).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, stored(s));
  }

  // C4
  @Test
  @TestSecurity(
      user = "receive-untracked",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-untracked")})
  void whatIsNotTrackedIsReceivedAndMovesNoStock() throws SQLException {
    var s = shop("receive-untracked");
    long flour = flourToCome(s, "0");
    long order = orderOf(flour);
    long puto = s.shop().plain();
    long line;
    try (Connection c = source.getConnection()) {
      line = PurchaseFixtures.line(c, order, puto, s.pack(), 1, "8");
    }
    receive(order, receipt(came(line, "5", "0"), came(flour, "25", "0")))
        .then()
        .statusCode(201)
        .body("lines.received", contains(25, 5))
        .body("lines.outstanding", contains(225, 3))
        .body("lines.tracked", contains(true, false))
        .body("receipts[0].lines.lineId", contains((int) line, (int) flour));
    onHand(puto, "0");
    StockApi.start(s.shop().puto(), StockApi.opening(puto, "7", "0")).then().statusCode(200);
    onHand(puto, "7");
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("opening 7 7"), StockShop.movements(c, puto));
      assertEquals(List.of("received 25 25"), StockShop.movements(c, s.flour().variant()));
    }
    receive(order, receipt(came(line, "3", "5"))).then().statusCode(201);
    onHand(puto, "10");
  }

  // C12
  @Test
  @TestSecurity(
      user = "receive-meanwhile",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-meanwhile")})
  void aReceiptOfWhatSomeoneReceivedMeanwhileIsRefused() throws SQLException {
    var s = shop("receive-meanwhile");
    long line = flourToCome(s, "0");
    long order = orderOf(line);
    receive(order, receipt(came(line, "100", "0"))).then().statusCode(201);
    var before = stored(s);
    for (String shown : List.of("0", "99.999", "250"))
      receive(order, receipt(came(line, "250", shown)))
          .then()
          .statusCode(409)
          .body("detail", is("Goods were received meanwhile"));
    assertEquals(before, stored(s));
    receive(order, receipt(came(line, "125", "100.000")))
        .then()
        .statusCode(201)
        .body("lines.received", contains(225));
    onHand(s.flour().variant(), "225");
  }

  // C8
  @Test
  @TestSecurity(
      user = "receive-replayed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-replayed")})
  void aReceiptSentAgainIsReceivedOnce() throws SQLException {
    var s = shop("receive-replayed");
    long line = flourToCome(s, "0");
    long order = orderOf(line);
    long pieces;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.shop().small(), "0");
      pieces = PurchaseFixtures.line(c, order, s.shop().small(), s.crate(), 24, "2");
    }
    var body = receipt(came(line, "100", "0"), came(pieces, "24", "0"));
    var first = receive(order, body).then().statusCode(201).extract().asString();
    var before = stored(s);
    assertEquals(first, receive(order, body).then().statusCode(200).extract().asString());
    var otherwise =
        with(
            with(body, "lines", List.of(came(pieces, "24.0", "0"), came(line, "100.000", "0"))),
            "reference",
            "  DR 1042 ");
    assertEquals(first, receive(order, otherwise).then().statusCode(200).extract().asString());
    assertEquals(before, stored(s));
    PurchaseApi.closeOrder(order).then().statusCode(200);
    receive(order, body)
        .then()
        .statusCode(200)
        .body("status", is("closed"))
        .body("receipts", hasSize(1));
    onHand(s.flour().variant(), "100");
  }

  // C8
  @Test
  @TestSecurity(
      user = "receive-key-used",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-key-used")})
  void aKeyThatReceivedSomethingElseIsRefusedWithNothingSaidOfIt() throws SQLException {
    var s = shop("receive-key-used");
    long line = flourToCome(s, "0");
    long order = orderOf(line);
    long other = flourToCome(s, "0");
    long pieces;
    try (Connection c = source.getConnection()) {
      pieces = PurchaseFixtures.line(c, order, s.shop().small(), s.crate(), 24, "2");
    }
    var body = receipt(came(line, "100", "0"));
    receive(order, body).then().statusCode(201);
    var before = stored(s);
    for (var changed :
        List.of(
            with(body, "reference", "DR 1043"),
            without(body, "reference"),
            with(body, "lines", List.of(came(line, "99", "100"))),
            with(body, "lines", List.of(came(pieces, "100", "0"))),
            with(body, "lines", List.of(came(line, "100", "100"), came(pieces, "24", "0")))))
      keyUsed(receive(order, changed));
    keyUsed(receive(orderOf(other), with(body, "lines", List.of(came(other, "100", "0")))));
    assertEquals(before, stored(s));
  }

  private static void keyUsed(Response answer) {
    answer
        .then()
        .statusCode(409)
        .body("detail", is("Idempotency key already used"))
        .body("$", not(hasKey("receipts")));
  }

  // C2
  @Test
  @TestSecurity(
      user = "receive-rest",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-rest")})
  void whoeverReceivesTheRestClosesThePurchaseOrder() throws SQLException {
    var s = shopOf("receive-rest");
    long flour = flourToCome(s, "0");
    long order = orderOf(flour);
    long pieces;
    try (Connection c = source.getConnection()) {
      pieces = PurchaseFixtures.line(c, order, s.shop().small(), s.crate(), 24, "2");
    }
    receive(order, receipt(came(flour, "250", "0")))
        .then()
        .statusCode(201)
        .body("status", is("ordered"))
        .body("progress", is("partly"));
    clock.pin(manila("2027-01-06T09:30:00"));
    var last = receipt(came(pieces, "48", "0"));
    var closed =
        receive(order, last)
            .then()
            .statusCode(201)
            .body("status", is("closed"))
            .body("progress", is("fully"))
            .body("lines.outstanding", contains(0, 0))
            .body("receipts", hasSize(2))
            .extract()
            .asString();
    receiving("").then().body("items", hasSize(0));
    assertEquals(closed, toReceive(order).then().statusCode(200).extract().asString());
    var before = stored(s);
    assertEquals(closed, receive(order, last).then().statusCode(200).extract().asString());
    receive(order, receipt(came(pieces, "1", "48")))
        .then()
        .statusCode(409)
        .body("detail", is("This purchase order is now closed"));
    assertEquals(before, stored(s));
    try (Connection c = source.getConnection()) {
      var row =
          TestSql.one(
              c,
              "SELECT o.closed_at, e.subject FROM purchase_order o JOIN external_identity e ON"
                  + " e.user_id = o.closed_by_user_id WHERE o.id = ?",
              order);
      assertEquals("receive-rest", row.get("subject"));
      assertEquals(
          manila("2027-01-06T09:30:00"), ((java.sql.Timestamp) row.get("closed_at")).toInstant());
      assertEquals(List.of(), AuditRows.entries(c, s.tenant()));
    }
  }

  // C3
  @Test
  @TestSecurity(
      user = "receive-more",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-more")})
  void moreThanWasOrderedIsReceivedAsItCame() throws SQLException {
    var s = shop("receive-more");
    long line = flourToCome(s, "0");
    long order = orderOf(line);
    receive(order, receipt(came(line, "262.5", "0")))
        .then()
        .statusCode(201)
        .body("status", is("closed"))
        .body("progress", is("fully"))
        .body("lines.received", contains(262.5f))
        .body("lines.outstanding", contains(0))
        .body("receipts[0].lines.baseQuantity", contains(262.5f));
    onHand(s.flour().variant(), "262.5");
  }

  // C6
  @Test
  @TestSecurity(
      user = "receive-not-sold",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-not-sold")})
  void whatIsNotForSaleIsReceived() throws SQLException {
    var s = shop("receive-not-sold");
    long line = flourToCome(s, "3");
    try (Connection c = source.getConnection()) {
      assertEquals(
          0,
          TestSql.rows(
                  c,
                  "SELECT id FROM selling_unit WHERE variant_id = ? AND active",
                  s.flour().variant())
              .size());
    }
    receive(orderOf(line), receipt(came(line, "25", "0"))).then().statusCode(201);
    onHand(s.flour().variant(), "28");
  }

  // Plan PI15, A-N1 and B-PO1
  @Test
  @TestSecurity(
      user = "receive-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-branch")})
  void whatComesEntersTheBranchItWasOrderedFor() throws SQLException {
    var s = shop("receive-branch");
    long atMain = flourToCome(s, "5");
    long atCebu = flourToCome(s, "5");
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      TestSql.execute(
          c,
          "UPDATE purchase_order SET branch_id = ? WHERE id = (SELECT po_id FROM"
              + " purchase_order_line WHERE id = ?)",
          cebu,
          atCebu);
    }
    receive(orderOf(atCebu), receipt(came(atCebu, "100", "0"))).then().statusCode(201);
    receive(orderOf(atMain), receipt(came(atMain, "50", "0"))).then().statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals("100", BranchFixtures.onHand(c, cebu, s.flour().variant()));
      assertEquals("55", BranchFixtures.onHand(c, main, s.flour().variant()));
    }
    StockApi.movements(s.flour().variant(), "")
        .then()
        .statusCode(200)
        .body("items.change", contains(50, 100))
        .body("items.branchId", contains((int) main, (int) cebu));
  }

  // Plan PI15, B-PO1
  @Test
  @TestSecurity(
      user = "receiving-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receiving-branch")})
  void whatIsToComeSaysWhereAndIsListedOfABranch() throws SQLException {
    var s = shopOf("receiving-branch");
    int main;
    int cebu;
    long order;
    try (Connection c = source.getConnection()) {
      main = (int) BranchFixtures.first(c, s.tenant());
      cebu = (int) BranchFixtures.cebu(c, s.tenant());
      expected(c, s, "ordered", "2027-01-08");
      order = expected(c, s, "ordered", "2027-01-09");
      BranchFixtures.at(c, "purchase_order", order, cebu);
      expected(c, s, "ordered", null);
    }
    receiving("")
        .then()
        .statusCode(200)
        .body("items.number", contains(1, 2, 3))
        .body("items.branchId", contains(main, cebu, main));
    receiving("branchId=" + cebu).then().statusCode(200).body("items.number", contains(2));
    var first = receiving("limit=1&branchId=" + main).then().body("items.number", contains(1));
    receiving(
            "limit=1&branchId=" + main + "&after=" + first.extract().path("nextCursor"))
        .then()
        .statusCode(200)
        .body("items.number", contains(3))
        .body("nextCursor", nullValue());
    toReceive(order).then().statusCode(200).body("branchId", is(cebu));
  }
}
