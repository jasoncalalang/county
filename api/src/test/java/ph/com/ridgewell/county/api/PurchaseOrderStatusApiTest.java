package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PurchaseApi.came;
import static ph.com.ridgewell.county.api.PurchaseApi.cancelOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.closeOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.order;
import static ph.com.ridgewell.county.api.PurchaseApi.orderId;
import static ph.com.ridgewell.county.api.PurchaseApi.orderedId;
import static ph.com.ridgewell.county.api.PurchaseApi.placeOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.readOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.receipt;
import static ph.com.ridgewell.county.api.PurchaseApi.receive;
import static ph.com.ridgewell.county.api.PurchaseApi.saveSupplier;
import static ph.com.ridgewell.county.api.PurchaseApi.supplier;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** A purchase order that is ordered, closed or cancelled (plan PI14, P7 to P9). */
@QuarkusTest
class PurchaseOrderStatusApiTest {
  private static final Instant AT = manila("2027-01-05T10:00:00");
  private static final Instant LATER = manila("2027-01-06T09:30:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinTheClock() {
    clock.pin(AT);
  }

  @AfterEach
  void releaseTheClock() {
    clock.release();
  }

  private PurchaseShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PurchaseShop.make(c, subject);
    }
  }

  private List<Object> stored(PurchaseShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  private Map<String, Object> row(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.one(c, "SELECT * FROM purchase_order WHERE id = ?", order);
    }
  }

  private long owner(PurchaseShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.owner(c, s.tenant());
    }
  }

  private static void refused(Response answer, String why) {
    answer.then().statusCode(409).body("detail", is(why));
  }

  /** The actions and numbers of the purchasing log, newest first. */
  private static void logged(String action, int number) {
    given()
        .basePath("")
        .get("/api/audit-log?area=purchasing&limit=1")
        .then()
        .statusCode(200)
        .body("items.action", contains(action))
        .body("items.purchaseOrderNumber", contains(number))
        .body("items[0].changes", hasSize(0));
  }

  // P7
  @Test
  @TestSecurity(
      user = "po-ordered",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-ordered")})
  void aDraftIsOrderedAndKeepsWhatTheSupplierWasCalled() throws SQLException {
    var s = shop("po-ordered");
    long id = orderId(order(s.supplier(), s.tenSacks()));
    clock.pin(LATER);
    placeOrder(id, 1)
        .then()
        .statusCode(200)
        .body("status", is("ordered"))
        .body("number", is(1))
        .body("revision", is(1))
        .body("supplierName", is("Acme"))
        .body("createdAt", is("2027-01-05T02:00:00Z"))
        .body("orderedAt", is("2027-01-06T01:30:00Z"))
        .body("closedAt", nullValue())
        .body("lines.productName", contains("Flour"));
    assertEquals(owner(s), AuditRows.id(row(id), "ordered_by_user_id"));
    logged("purchase_order_ordered", 1);
    saveSupplier(s.supplier(), supplier("Bayan Mills")).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE product SET name = 'Harina' WHERE id = ?", s.flour().product());
    }
    readOrder(id)
        .then()
        .body("supplierName", is("Acme"))
        .body("lines.productName", contains("Flour"));
    var before = stored(s);
    refused(placeOrder(id, 1), "This purchase order is now ordered");
    assertEquals(before, stored(s));
  }

  // P7
  @Test
  @TestSecurity(
      user = "po-order-shown",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-order-shown")})
  void onlyTheDraftTheScreenShowedIsOrdered() throws SQLException {
    var s = shop("po-order-shown");
    long id = orderId(order(s.supplier(), s.tenSacks()));
    var before = stored(s);
    for (Integer revision : new Integer[] {null, 0, -1})
      placeOrder(id, revision)
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("revision"));
    refused(placeOrder(id, 2), "This draft was changed: check it before ordering");
    placeOrder(Long.MAX_VALUE, 1).then().statusCode(404);
    assertEquals(before, stored(s));
    placeOrder(id, 1).then().statusCode(200);
  }

  // P7: what is ordered stays so, and 1.9 read as 1 would order it
  @Test
  @TestSecurity(
      user = "po-order-revision",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-order-revision")})
  void aRevisionThatIsNoWholeNumberOrTooLargeIsRefusedOnItsField() throws SQLException {
    var s = shop("po-order-revision");
    long id = orderId(order(s.supplier(), s.tenSacks()));
    var before = stored(s);
    for (String revision : List.of("1.9", "0.5", "2147483648", "99999999999", "1e400", "1e-400")) {
      var sent = new BigDecimal(revision);
      var answer =
          placeOrder(id, sent)
              .then()
              .statusCode(422)
              .body("errors.keySet()", contains("revision"))
              .extract()
              .asString();
      assertFalse(answer.contains(sent.toString()), answer);
    }
    refused(
        placeOrder(id, Integer.MAX_VALUE), "This draft was changed: check it before ordering");
    assertEquals(before, stored(s));
  }

  // P7
  @Test
  @TestSecurity(
      user = "po-order-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-order-retired")})
  void nothingIsOrderedOfARetiredSupplier() throws SQLException {
    var s = shop("po-order-retired");
    long id = orderId(order(s.supplier(), s.tenSacks()));
    saveSupplier(s.supplier(), with(supplier("Acme"), "active", false)).then().statusCode(200);
    var before = stored(s);
    refused(placeOrder(id, 1), "This supplier is retired");
    assertEquals(before, stored(s));
    saveSupplier(s.supplier(), with(supplier("Acme"), "active", true)).then().statusCode(200);
    placeOrder(id, 1).then().statusCode(200);
  }

  // P9
  @Test
  @TestSecurity(
      user = "po-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-closed")})
  void anOrderedOneIsClosedOnceAndADraftIsNot() throws SQLException {
    var s = shop("po-closed");
    long draft = orderId(order(s.supplier(), s.tenSacks()));
    long id = orderedId(order(s.supplier(), s.tenSacks()));
    clock.pin(LATER);
    closeOrder(id)
        .then()
        .statusCode(200)
        .body("status", is("closed"))
        .body("number", is(2))
        .body("supplierName", is("Acme"))
        .body("orderedAt", is("2027-01-05T02:00:00Z"))
        .body("closedAt", is("2027-01-06T01:30:00Z"));
    assertEquals(owner(s), AuditRows.id(row(id), "closed_by_user_id"));
    logged("purchase_order_closed", 2);
    var before = stored(s);
    refused(closeOrder(id), "This purchase order is now closed");
    refused(placeOrder(id, 1), "This purchase order is now closed");
    refused(closeOrder(draft), "This purchase order is now draft");
    closeOrder(Long.MAX_VALUE).then().statusCode(404);
    assertEquals(before, stored(s));
  }

  // P8
  @Test
  @TestSecurity(
      user = "po-cancelled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-cancelled")})
  void aDraftAndAnOrderedOneAreCancelledAndAreThenDoneWith() throws SQLException {
    var s = shop("po-cancelled");
    long draft = orderId(order(s.supplier(), s.tenSacks()));
    long ordered = orderedId(order(s.supplier(), s.tenSacks()));
    long closed = orderedId(order(s.supplier(), s.tenSacks()));
    closeOrder(closed).then().statusCode(200);
    clock.pin(LATER);
    int number = 0;
    for (long id : new long[] {draft, ordered}) {
      cancelOrder(id)
          .then()
          .statusCode(200)
          .body("status", is("cancelled"))
          .body("supplierName", is("Acme"))
          .body("closedAt", is("2027-01-06T01:30:00Z"));
      assertEquals(owner(s), AuditRows.id(row(id), "closed_by_user_id"));
      logged("purchase_order_cancelled", ++number);
    }
    saveSupplier(s.supplier(), supplier("Bayan Mills")).then().statusCode(200);
    // What was never ordered has captured no name; what was, has.
    readOrder(draft).then().body("supplierName", is("Bayan Mills"));
    readOrder(ordered).then().body("supplierName", is("Acme"));
    var before = stored(s);
    for (long id : new long[] {draft, ordered})
      for (var again : List.of(cancelOrder(id), placeOrder(id, 1), closeOrder(id)))
        refused(again, "This purchase order is now cancelled");
    refused(cancelOrder(closed), "This purchase order is now closed");
    cancelOrder(Long.MAX_VALUE).then().statusCode(404);
    assertEquals(before, stored(s));
    PurchaseApi.createOrder(order(s.supplier(), s.tenSacks()))
        .then()
        .statusCode(201)
        .body("number", is(4));
  }

  // C2
  @Test
  @TestSecurity(
      user = "po-closed-by",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-closed-by")})
  void theOwnerSeesWhoClosedAPurchaseOrderAndWhen() throws SQLException {
    var s = shop("po-closed-by");
    long received = orderedId(order(s.supplier(), s.tenSacks()));
    long closed = orderedId(order(s.supplier(), s.tenSacks()));
    long cancelled = orderId(order(s.supplier(), s.tenSacks()));
    long open = orderedId(order(s.supplier(), s.tenSacks()));
    try (Connection c = source.getConnection()) {
      long staff = TestOwners.addStaff(c, s.tenant(), "po-closed-by-staff");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Ana' WHERE id = ?", staff);
      TestSql.execute(
          c, "UPDATE app_user SET display_name = 'Jo' WHERE id = ?", owner(s));
      // As a receipt of the rest leaves it.
      TestSql.execute(
          c,
          "UPDATE purchase_order SET status = 'closed', closed_by_user_id = ?, closed_at ="
              + " '2027-01-05T06:00:00Z' WHERE id = ?",
          staff,
          received);
    }
    readOrder(received)
        .then()
        .statusCode(200)
        .body("status", is("closed"))
        .body("closedByName", is("Ana"))
        .body("closedByRole", is("staff"))
        .body("closedAt", is("2027-01-05T06:00:00Z"));
    closeOrder(closed)
        .then()
        .statusCode(200)
        .body("closedByName", is("Jo"))
        .body("closedByRole", is("owner"));
    cancelOrder(cancelled)
        .then()
        .statusCode(200)
        .body("closedByName", is("Jo"))
        .body("closedByRole", is("owner"));
    readOrder(open)
        .then()
        .body("$", hasKey("closedByName"))
        .body("closedByName", nullValue())
        .body("$", hasKey("closedByRole"))
        .body("closedByRole", nullValue());
  }

  // C10
  @Test
  @TestSecurity(
      user = "po-received",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-received")})
  void whatIsClosedShortKeepsWhatCameAndTheOwnerSeesIt() throws SQLException {
    var s = shop("po-received");
    long id = orderedId(order(s.supplier(), s.tenSacks()));
    long line = readOrder(id).jsonPath().getLong("lines[0].id");
    readOrder(id)
        .then()
        .body("progress", is("none"))
        .body("lines.received", contains(0))
        .body("lines.outstanding", contains(250))
        .body("receipts", hasSize(0));
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.flour().variant(), "0");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Jo' WHERE id = ?", owner(s));
    }
    receive(id, receipt(came(line, "100.5", "0"))).then().statusCode(201);
    clock.pin(LATER);
    receive(id, without(receipt(came(line, "50", "100.5")), "reference")).then().statusCode(201);
    readOrder(id).then().body("status", is("ordered")).body("progress", is("partly"));
    closeOrder(id)
        .then()
        .statusCode(200)
        .body("status", is("closed"))
        .body("progress", is("partly"))
        .body("lines.baseQuantity", contains(250f))
        .body("lines.received", contains(150.5f))
        .body("lines.outstanding", contains(99.5f))
        .body("receipts", hasSize(2))
        .body("receipts.at", contains("2027-01-05T02:00:00Z", "2027-01-06T01:30:00Z"))
        .body("receipts.reference", contains("DR 1042", ""))
        .body("receipts.actorName", contains("Jo", "Jo"))
        .body("receipts.actorRole", contains("owner", "owner"))
        .body("receipts[0].lines.lineId", contains((int) line))
        .body("receipts[0].lines.baseQuantity", contains(100.5f))
        .body("receipts[0].lines.lotCode", contains(""));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("received 100.5 100.5", "received 50 150.5"),
          StockShop.movements(c, s.flour().variant()));
    }
  }

  // C10
  @Test
  @TestSecurity(
      user = "po-cancel-received",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-cancel-received")})
  void whatGoodsCameForIsNotCancelled() throws SQLException {
    var s = shop("po-cancel-received");
    long id = orderedId(order(s.supplier(), s.tenSacks()));
    long line = readOrder(id).jsonPath().getLong("lines[0].id");
    receive(id, receipt(came(line, "100", "0"))).then().statusCode(201);
    var before = stored(s);
    refused(cancelOrder(id), "Goods were received: close it instead");
    assertEquals(before, stored(s));
    closeOrder(id).then().statusCode(200);
    refused(cancelOrder(id), "This purchase order is now closed");
  }
}
