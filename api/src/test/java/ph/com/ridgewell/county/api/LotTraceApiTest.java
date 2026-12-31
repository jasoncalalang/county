package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.ProductionApi.and;
import static ph.com.ridgewell.county.api.ProductionApi.made;
import static ph.com.ridgewell.county.api.RecipeShop.part;
import static ph.com.ridgewell.county.api.StockApi.onOrder;
import static ph.com.ridgewell.county.api.StockShop.line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Where a lot came from, who received of it, and what an order was of (plan PI12, T1 and Y1). */
@QuarkusTest
class LotTraceApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinClock() {
    clock.pin(manila("2027-02-14T10:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  // T1
  @Test
  @TestSecurity(
      user = "lot-trace",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-trace")})
  void aLotSaysWhatItIsOfAndEveryDeliveryOfItWhoReceivedIt() throws SQLException {
    StockShop s;
    long ofRosa;
    long ofBen;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-trace");
      StockShop.track(c, s.small(), "0");
      StockShop.lots(c, s.tocino());
      ofRosa = s.order(c, "confirmed", line(s.smallPack(), "3"));
      ofBen = s.order(c, s.ben(), 1, "confirmed", line(s.smallPack(), "2"));
    }
    long lot =
        LotApi.receive(
                s.small(),
                LotApi.receipt(
                    "received", "6", "A1", "2027-02-20", "From the plant", UUID.randomUUID()))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("lot.id");
    LotApi.receive(s.small(), "received", "9", "B7", "2027-03-20").then().statusCode(201);
    onOrder(ofRosa, "deliver").then().statusCode(200);
    LotApi.remove(lot, "damaged", "1").then().statusCode(201);
    onOrder(ofBen, "deliver").then().statusCode(200);

    // Nothing is left of it, and it is still what a complaint leads to.
    LotApi.lot(lot)
        .then()
        .statusCode(200)
        .body("id", is((int) lot))
        .body("variantId", is((int) s.small()))
        .body("code", is("A1"))
        .body("expiresOn", is("2027-02-20"))
        .body("onHand", is(0))
        .body("expired", is(false))
        .body("daysLeft", is(6))
        .body("productId", is((int) s.tocino()))
        .body("productName", is("Tocino"))
        .body("variantLabel", is("250 g"))
        .body("unitName", is("Pack"))
        .body("createdAt", is("2027-02-14T02:00:00Z"))
        .body("alsoAt", hasSize(0))
        .body("size()", is(14));
    LotApi.movements(lot, "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("delivered", "damaged", "delivered", "received"))
        .body("items.change", contains(-2, -1, -3, 6))
        .body("items.lotId", contains((int) lot, (int) lot, (int) lot, (int) lot))
        .body("items.orderId", contains(is((int) ofBen), nullValue(), is((int) ofRosa), nullValue()))
        .body("items.orderNumber", contains(is(2), nullValue(), is(1), nullValue()))
        .body("items.resellerName", contains(is("Ben"), nullValue(), is("Rosa"), nullValue()))
        .body("items[3].note", is("From the plant"))
        .body("items[3].actorRole", is("owner"))
        .body("nextCursor", nullValue());
    // The variant's history says it too, of the deliveries of every lot.
    StockApi.movements(s.small(), "?limit=1").then().body("items.resellerName", contains("Ben"));
  }

  // Y1: the deliveries of D1 and D2.
  @Test
  @TestSecurity(
      user = "lot-trace-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-trace-order")})
  void anOrderSaysWhichLotsItWasDeliveredFrom() throws SQLException {
    StockShop s;
    long sooner;
    long later;
    long fromLots;
    long fromNone;
    long placed;
    long untracked;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-trace-order");
      StockShop.track(c, s.small(), "4");
      StockShop.track(c, s.loose(), "2");
      StockShop.lots(c, s.tocino());
      later = StockShop.lot(c, s.small(), "Later", "2027-02-20", "10");
      sooner = StockShop.lot(c, s.small(), "Sooner", null, "5");
      fromLots = s.order(c, "confirmed", line(s.smallPack(), "12"));
      fromNone =
          s.order(c, "confirmed", line(s.smallPack(), "20"), line(s.kilo(), "1.25"));
      placed = s.order(c, "placed", line(s.smallPack(), "1"));
      untracked = s.order(c, "confirmed", line(s.putoPack(), "3"));
    }
    LotApi.ofOrder(fromLots).then().statusCode(200).body("items", hasSize(0));
    for (long order : new long[] {fromLots, fromNone, untracked})
      onOrder(order, "deliver").then().statusCode(200);
    LotApi.ofOrder(fromLots)
        .then()
        .statusCode(200)
        .body("items.lotId", contains((int) later, (int) sooner))
        .body("items.code", contains("Later", "Sooner"))
        .body("items.expiresOn", contains(is("2027-02-20"), nullValue()))
        .body("items.quantity", contains(10, 2))
        .body("items.variantId", contains((int) s.small(), (int) s.small()))
        .body("items.productName", contains("Tocino", "Tocino"))
        .body("items.variantLabel", contains("250 g", "250 g"))
        .body("items.unitName", contains("Pack", "Pack"))
        .body("items[0].size()", is(8));
    // Longganisa is tracked and has no lots, so all of it is of none.
    LotApi.ofOrder(fromNone)
        .then()
        .statusCode(200)
        .body("items.lotId", contains(is((int) sooner), nullValue(), nullValue()))
        .body("items.code", contains(is("Sooner"), nullValue(), nullValue()))
        .body("items.quantity", contains(is(3), is(17), is(1.25f)))
        .body("items.productName", contains("Tocino", "Tocino", "Longganisa"));
    for (long order : new long[] {placed, untracked})
      LotApi.ofOrder(order).then().statusCode(200).body("items", hasSize(0));
  }

  // T1
  @Test
  @TestSecurity(
      user = "lot-trace-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-trace-pages")})
  void theMovementsOfALotComeInPagesAndABadPageIsRefused() throws SQLException {
    long lot;
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, "lot-trace-pages");
      StockShop.track(c, s.small(), "0");
      StockShop.lots(c, s.tocino());
      lot = StockShop.lot(c, s.small(), "A1", null, "10");
    }
    LotApi.remove(lot, "lost", "1").then().statusCode(201);
    LotApi.remove(lot, "lost", "2").then().statusCode(201);
    String next =
        LotApi.movements(lot, "?limit=2")
            .then()
            .statusCode(200)
            .body("items.change", contains(-2, -1))
            .body("nextCursor", notNullValue())
            .extract()
            .path("nextCursor");
    LotApi.movements(lot, "?limit=2&after=" + next)
        .then()
        .statusCode(200)
        .body("items", hasSize(1))
        .body("items.change", contains(10))
        .body("nextCursor", nullValue());
    for (String bad : new String[] {"limit=0", "limit=201", "limit=abc", "limit="})
      LotApi.movements(lot, "?" + bad).then().statusCode(422).body("errors.keySet()", containsInAnyOrder("limit"));
    for (String bad : new String[] {"after=", "after=x", "after=!!!"})
      LotApi.movements(lot, "?" + bad).then().statusCode(422).body("errors.keySet()", containsInAnyOrder("after"));
  }

  // Plan PI13, B18
  @Test
  @TestSecurity(
      user = "lot-trace-run",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-trace-run")})
  void aLotSaysWhichRunMadeItAndWhichUsedIt() throws SQLException {
    StockShop s;
    long order;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-trace-run");
      StockShop.track(c, s.small(), "0");
      StockShop.lots(c, s.tocino());
      order = s.order(c, "confirmed", line(s.smallPack(), "3"));
    }
    int making =
        ProductionApi.record(and(made(s.small(), "96"), "lotCode", "\"A1\""))
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    int using =
        ProductionApi.record(made(s.plain(), "10", part(s.small(), "2")))
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    onOrder(order, "deliver").then().statusCode(200);
    long lot;
    try (Connection c = source.getConnection()) {
      lot = TestSql.id(TestSql.one(c, "SELECT id FROM stock_lot WHERE tenant_id = ?", s.tenant()));
    }
    LotApi.movements(lot, "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("delivered", "used", "produced"))
        .body("items.change", contains(-3, -2, 96))
        .body("items.productionRunId", contains(nullValue(), is(using), is(making)))
        .body("items.orderId", contains(is((int) order), nullValue(), nullValue()));
  }

  // Plan PI14, H1
  @Test
  @TestSecurity(
      user = "lot-trace-supplier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-trace-supplier")})
  void aLotSaysWhichPurchaseOrderItCameWithAndOfWhom() throws SQLException {
    PurchaseShop s;
    long order;
    long line;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "lot-trace-supplier");
      StockShop.track(c, s.shop().small(), "0");
      StockShop.lots(c, s.shop().tocino());
      order =
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.shop().small(), "ordered");
      line = PurchaseFixtures.lineOf(c, order);
    }
    ProductionApi.record(and(made(s.shop().small(), "5"), "lotCode", "\"A1\""))
        .then()
        .statusCode(201);
    PurchaseApi.receive(
            order,
            PurchaseApi.receipt(
                PurchaseApi.inLot(PurchaseApi.came(line, "4", "0"), "a1", null)))
        .then()
        .statusCode(201);
    long lot = StockApi.movements(s.shop().small(), "").jsonPath().getLong("items[0].lotId");
    LotApi.movements(lot, "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("received", "produced"))
        .body("items.purchaseOrderId", contains(is((int) order), nullValue()))
        .body("items.purchaseOrderNumber", contains(is(1), nullValue()))
        .body("items.supplierName", contains(is("Acme"), nullValue()));
  }

  // Plan PI15, C-L1
  @Test
  @TestSecurity(
      user = "lot-trace-transfer",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-trace-transfer")})
  void aLotSaysWhichTransferItCameByAndFromWhere() throws SQLException {
    long small;
    long main;
    long cebu;
    long here;
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, "lot-trace-transfer");
      small = s.small();
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.stock(c, main, small, "0");
      StockShop.lots(c, s.tocino());
      here =
          StockShop.lotAt(
              c, BranchFixtures.level(c, main, small), "A1", "2027-02-20", "10");
    }
    int transfer =
        TransferApi.sendLots(main, cebu, TransferApi.lotLine(here, "4"))
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    LotApi.movements(here, "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("transfer_out", "received"))
        .body("items.transferId", contains(is(transfer), nullValue()))
        .body("items.otherBranchId", contains(is((int) cebu), nullValue()));
    long there = LotApi.lot(here).jsonPath().getLong("alsoAt[0].lotId");
    LotApi.movements(there, "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("transfer_in"))
        .body("items.transferId", contains(transfer))
        .body("items.otherBranchId", contains((int) main));
    // The variant's history says it too, at each branch.
    StockApi.movements(small, "?limit=2")
        .then()
        .body("items.otherBranchId", contains((int) main, (int) cebu));
  }
}
