package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.PurchaseApi.came;
import static ph.com.ridgewell.county.api.PurchaseApi.receipt;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Suppliers, purchase orders and what came of them across tenants (plan PI14, I1 and I2). */
@QuarkusTest
class PurchaseIsolationTest {
  @Inject AgroalDataSource source;

  /** A business with a supplier of this name and a draft of its Tocino from it. */
  record Buyer(StockShop shop, long supplier, long draft) {}

  private Buyer buyer(String subject, String supplier) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, subject);
      long id = PurchaseFixtures.supplier(c, shop.tenant(), supplier);
      return new Buyer(
          shop, id, PurchaseFixtures.order(c, shop.tenant(), id, shop.small(), "draft"));
    }
  }

  private Buyer another() throws SQLException {
    return buyer("purchase-iso-a-" + UUID.randomUUID(), "Of another");
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-suppliers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-suppliers")})
  void theSuppliersOfAnotherBusinessAreNotListed() throws SQLException {
    buyer("purchase-iso-suppliers", "Acme");
    another();
    PurchaseApi.suppliers().then().statusCode(200).body("name", contains("Acme"));
  }

  private static void notFound(Response response) {
    response.then().statusCode(404).body("detail", is("Not found"));
  }

  /** What a business keeps of its purchasing, as stored. */
  private List<Object> stored(Buyer b) throws SQLException {
    try (Connection c = source.getConnection()) {
      List<Object> stored = new ArrayList<>();
      for (String table :
          List.of(
              "supplier",
              "purchase_order",
              "purchase_order_line",
              "purchase_receipt",
              "purchase_receipt_line",
              "stock_level",
              "stock_movement",
              "audit_entry"))
        stored.addAll(
            TestSql.rows(
                c,
                "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY id",
                b.shop().tenant()));
      return stored;
    }
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-saved")})
  void aSupplierOfAnotherBusinessIsNotSaved() throws SQLException {
    var b = buyer("purchase-iso-saved", "Acme");
    var a = another();
    var ofA = stored(a);
    var ofB = stored(b);
    notFound(PurchaseApi.saveSupplier(a.supplier(), PurchaseApi.acme()));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    PurchaseApi.saveSupplier(b.supplier(), PurchaseApi.acme()).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-made",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-made")})
  void aPurchaseOrderNamesNothingOfAnotherBusiness() throws SQLException {
    PurchaseShop a;
    PurchaseShop b;
    try (Connection c = source.getConnection()) {
      a = PurchaseShop.make(c, "purchase-iso-made-a-" + UUID.randomUUID());
      b = PurchaseShop.make(c, "purchase-iso-made");
    }
    var good = PurchaseApi.order(b.supplier(), b.tenSacks());
    List<Object> ofA;
    List<Object> ofB;
    try (Connection c = source.getConnection()) {
      ofA = a.stored(c);
      ofB = b.stored(c);
    }
    notFound(PurchaseApi.createOrder(PurchaseApi.with(good, "supplierId", a.supplier())));
    notFound(
        PurchaseApi.createOrder(
            PurchaseApi.with(
                good,
                "lines",
                List.of(PurchaseApi.with(b.tenSacks(), "variantId", a.flour().variant())))));
    notFound(
        PurchaseApi.createOrder(
            PurchaseApi.with(
                good, "lines", List.of(PurchaseApi.with(b.tenSacks(), "unitId", a.sack())))));
    try (Connection c = source.getConnection()) {
      assertEquals(ofA, a.stored(c));
      assertEquals(ofB, b.stored(c));
    }
    PurchaseApi.createOrder(good).then().statusCode(201);
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-read",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-read")})
  void aPurchaseOrderOfAnotherBusinessIsNotRead() throws SQLException {
    var b = buyer("purchase-iso-read", "Acme");
    notFound(PurchaseApi.readOrder(another().draft()));
    PurchaseApi.readOrder(b.draft()).then().statusCode(200).body("supplierName", is("Acme"));
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-ordered",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-ordered")})
  void aPurchaseOrderOfAnotherBusinessIsNotOrdered() throws SQLException {
    var b = buyer("purchase-iso-ordered", "Acme");
    var a = another();
    var ofA = stored(a);
    var ofB = stored(b);
    notFound(PurchaseApi.placeOrder(a.draft(), 1));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    PurchaseApi.placeOrder(b.draft(), 1).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-closed")})
  void aPurchaseOrderOfAnotherBusinessIsNotClosed() throws SQLException {
    var b = buyer("purchase-iso-closed", "Acme");
    var a = another();
    long ofA = ordered(a);
    var before = stored(a);
    notFound(PurchaseApi.closeOrder(ofA));
    assertEquals(before, stored(a));
    PurchaseApi.closeOrder(ordered(b)).then().statusCode(200);
  }

  /** One more purchase order of a business, ordered; its id. */
  private long ordered(Buyer b) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PurchaseFixtures.order(
          c, b.shop().tenant(), b.supplier(), b.shop().small(), "ordered");
    }
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-cancelled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-cancelled")})
  void aPurchaseOrderOfAnotherBusinessIsNotCancelled() throws SQLException {
    var b = buyer("purchase-iso-cancelled", "Acme");
    var a = another();
    var before = stored(a);
    notFound(PurchaseApi.cancelOrder(a.draft()));
    assertEquals(before, stored(a));
    PurchaseApi.cancelOrder(b.draft()).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-listed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-listed")})
  void thePurchaseOrdersOfAnotherBusinessAreNotListed() throws SQLException {
    var b = buyer("purchase-iso-listed", "Acme");
    another();
    PurchaseApi.orders("")
        .then()
        .statusCode(200)
        .body("items.supplierName", contains("Acme"))
        .body("items.id", contains((int) b.draft()));
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-edited",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-edited")})
  void aPurchaseOrderOfAnotherBusinessIsNotSavedNorOneOfItsRecordsNamed() throws SQLException {
    var b = buyer("purchase-iso-edited", "Acme");
    var a = another();
    long packOfA;
    long packOfB;
    try (Connection c = source.getConnection()) {
      packOfA = UnitFixtures.seeded(c, a.shop().tenant(), "pack");
      packOfB = UnitFixtures.seeded(c, b.shop().tenant(), "pack");
    }
    var line = PurchaseApi.line(b.shop().small(), packOfB, 1, "2", "5");
    var good = PurchaseApi.order(b.supplier(), line);
    var ofA = stored(a);
    var ofB = stored(b);
    notFound(PurchaseApi.saveOrder(a.draft(), good));
    notFound(PurchaseApi.saveOrder(b.draft(), PurchaseApi.with(good, "supplierId", a.supplier())));
    for (var foreign :
        List.of(
            PurchaseApi.with(line, "variantId", a.shop().small()),
            PurchaseApi.with(line, "unitId", packOfA)))
      notFound(PurchaseApi.saveOrder(b.draft(), PurchaseApi.with(good, "lines", List.of(foreign))));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    PurchaseApi.saveOrder(b.draft(), good).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-last",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-last")})
  void whatAnotherBusinessLastBoughtIsNotRead() throws SQLException {
    var b = buyer("purchase-iso-last", "Acme");
    var a = another();
    ordered(a);
    notFound(PurchaseApi.lastLines(a.supplier()));
    PurchaseApi.lastLines(b.supplier()).then().statusCode(200).body("size()", is(0));
    ordered(b);
    PurchaseApi.lastLines(b.supplier()).then().statusCode(200).body("size()", is(1));
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-log",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-log")})
  void thePurchasingLogHoldsNothingOfAnotherBusiness() throws SQLException {
    var b = buyer("purchase-iso-log", "Acme");
    var a = another();
    // Entries of A's own, of a supplier and of a purchase order, as its operations write them.
    try (Connection c = source.getConnection()) {
      for (String[] entry :
          new String[][] {
            {"supplier_updated", "supplier_id", String.valueOf(a.supplier())},
            {"purchase_order_ordered", "purchase_order_id", String.valueOf(a.draft())}
          })
        TestSql.execute(
            c,
            "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action,"
                + entry[1]
                + ") VALUES (?, now(), ?, ?, ?)",
            a.shop().tenant(),
            AuditRows.owner(c, a.shop().tenant()),
            entry[0],
            Long.parseLong(entry[2]));
    }
    PurchaseApi.placeOrder(b.draft(), 1).then().statusCode(200);
    io.restassured.RestAssured.given()
        .basePath("")
        .get("/api/audit-log?area=purchasing")
        .then()
        .statusCode(200)
        .body("items.action", contains("purchase_order_ordered"))
        .body("items.purchaseOrderNumber", contains(1));
  }

  // I2
  @Test
  @TestSecurity(
      user = "purchase-iso-to-come",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-to-come")})
  void whatIsToComeToAnotherBusinessIsNotRead() throws SQLException {
    var b = buyer("purchase-iso-to-come", "Acme");
    long ofA = ordered(another());
    long ofB = ordered(b);
    notFound(PurchaseApi.toReceive(ofA));
    PurchaseApi.toReceive(ofB).then().statusCode(200).body("supplierName", is("Acme"));
    PurchaseApi.receiving("")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) ofB))
        .body("items.supplierName", contains("Acme"));
  }

  // I2 and C11
  @Test
  @TestSecurity(
      user = "purchase-iso-receive",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-receive")})
  void nothingIsReceivedForAnotherBusinessNorOfALineOfTheirs() throws SQLException {
    var a = another();
    var b = buyer("purchase-iso-receive", "Acme");
    long ofA = ordered(a);
    long ofB = ordered(b);
    long lineOfA;
    long lineOfB;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, a.shop().small(), "0");
      StockShop.track(c, b.shop().small(), "0");
      lineOfA = PurchaseFixtures.lineOf(c, ofA);
      lineOfB = PurchaseFixtures.lineOf(c, ofB);
    }
    var before = List.of(stored(a), stored(b));
    notFound(PurchaseApi.receive(ofA, receipt(came(lineOfA, "4", "0"))));
    notFound(PurchaseApi.receive(ofA, receipt(came(lineOfB, "4", "0"))));
    notFound(PurchaseApi.receive(ofB, receipt(came(lineOfA, "4", "0"))));
    notFound(PurchaseApi.receive(ofB, receipt(came(lineOfB, "4", "0"), came(lineOfA, "4", "0"))));
    assertEquals(before, List.of(stored(a), stored(b)));
    PurchaseApi.receive(ofB, receipt(came(lineOfB, "4", "0"))).then().statusCode(201);
  }

  // I2, against T7
  @Test
  @TestSecurity(
      user = "purchase-iso-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-key")})
  void aKeyThatAnotherBusinessReceivedWithIsNotSpentHere() throws SQLException {
    var a = another();
    var b = buyer("purchase-iso-key", "Acme");
    long ofB = ordered(b);
    Object keyOfA;
    long lineOfB;
    try (Connection c = source.getConnection()) {
      long lineOfA = PurchaseFixtures.lineOf(c, ordered(a));
      long receipt =
          PurchaseFixtures.receipt(c, lineOfA, AuditRows.owner(c, a.shop().tenant()), "4");
      keyOfA =
          TestSql.one(c, "SELECT idempotency_key FROM purchase_receipt WHERE id = ?", receipt)
              .get("idempotency_key");
      lineOfB = PurchaseFixtures.lineOf(c, ofB);
    }
    var before = stored(a);
    var body = PurchaseApi.with(receipt(came(lineOfB, "4", "0")), "idempotencyKey", keyOfA);
    PurchaseApi.receive(ofB, body)
        .then()
        .statusCode(201)
        .body("id", is((int) ofB))
        .body("receipts.lines.lineId", contains(contains((int) lineOfB)));
    assertEquals(before, stored(a));
  }

  // O1
  @Test
  @TestSecurity(
      user = "purchase-iso-on-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-on-order")})
  void whatAnotherBusinessOrderedIsNotOnOrder() throws SQLException {
    var b = buyer("purchase-iso-on-order", "Acme");
    ordered(another());
    try (Connection c = source.getConnection()) {
      StockShop.track(c, b.shop().small(), "0");
    }
    StockApi.list("").then().statusCode(200).body("items.onOrder", contains(0, 0));
    ordered(b);
    StockApi.list("").then().body("items.onOrder", contains(10, 0));
  }
}
