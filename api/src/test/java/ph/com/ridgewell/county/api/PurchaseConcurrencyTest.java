package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
import org.junit.jupiter.api.Test;

/** Suppliers and purchase orders changed two at once (plan PI14, K1 to K4e), on real locks. */
@QuarkusTest
class PurchaseConcurrencyTest {
  /** The locks a service takes to write the row; a foreign key's check of it does not wait. */
  private static final String HOLD_BUSINESS =
      "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE";

  @Inject AgroalDataSource source;

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  // K1
  @Test
  @TestSecurity(
      user = "purchase-lock-name",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-name")})
  void aSupplierWaitsForTheBusinessAndSeesTheNameThatWasTakenMeanwhile() throws Exception {
    var s = shop("purchase-lock-name");
    BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(holder, HOLD_BUSINESS, s.tenant());
              PurchaseFixtures.supplier(holder, s.tenant(), "ACME");
            },
            true,
            () -> PurchaseApi.createSupplier(PurchaseApi.supplier("Acme")))
        .then()
        .statusCode(409)
        .body("detail", is("An active supplier already has this name"));
    PurchaseApi.suppliers().then().body("name", contains("ACME"));
  }

  // K2
  @Test
  @TestSecurity(
      user = "purchase-lock-number",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-number")})
  void aPurchaseOrderWaitsForTheBusinessAndTakesTheNumberAfterTheOneItWaitedFor() throws Exception {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "purchase-lock-number");
    }
    BlockedRequest.whileHeld(
            source,
            holder ->
                PurchaseFixtures.order(
                    holder, s.tenant(), s.supplier(), s.flour().variant(), "draft"),
            true,
            () -> PurchaseApi.createOrder(PurchaseApi.order(s.supplier(), s.tenSacks())))
        .then()
        .statusCode(201)
        .body("number", is(2));
  }

  // K2 and P3
  @Test
  @TestSecurity(
      user = "purchase-lock-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-key")})
  void aRetryThatOvertakesItsFirstPressAnswersWithWhatThatOneMade() throws Exception {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "purchase-lock-key");
    }
    var body = PurchaseApi.order(s.supplier(), s.tenSacks());
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder -> TestSql.rows(holder, HOLD_BUSINESS, s.tenant()),
            true,
            List.of(() -> PurchaseApi.createOrder(body), () -> PurchaseApi.createOrder(body)));
    assertEquals(
        List.of(200, 201), answers.stream().map(Response::statusCode).sorted().toList());
    assertEquals(
        answers.get(0).jsonPath().getLong("id"), answers.get(1).jsonPath().getLong("id"));
  }

  // K2
  @Test
  @TestSecurity(
      user = "purchase-lock-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-two")})
  void twoPurchaseOrdersAtOnceGetTwoNumbers() throws Exception {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "purchase-lock-two");
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder -> TestSql.rows(holder, HOLD_BUSINESS, s.tenant()),
            true,
            List.of(
                () -> PurchaseApi.createOrder(PurchaseApi.order(s.supplier(), s.tenSacks())),
                () -> PurchaseApi.createOrder(PurchaseApi.order(s.supplier(), s.tenSacks()))));
    assertEquals(List.of(201, 201), answers.stream().map(Response::statusCode).toList());
    assertEquals(
        List.of(1, 2), answers.stream().map(a -> a.jsonPath().getInt("number")).sorted().toList());
  }

  /** What an action takes to write a purchase order; then it is ordered as the action does. */
  private static void ordered(Connection holder, long order) throws SQLException {
    TestSql.rows(holder, "SELECT id FROM purchase_order WHERE id = ? FOR NO KEY UPDATE", order);
    TestSql.execute(
        holder,
        "UPDATE purchase_order SET status = 'ordered', supplier_name = 'Acme', ordered_at = now(),"
            + " ordered_by_user_id = created_by_user_id WHERE id = ?",
        order);
  }

  // K4
  @Test
  @TestSecurity(
      user = "purchase-lock-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-order")})
  void aSecondOrderOfADraftWaitsForTheFirstAndIsRefused() throws Exception {
    PurchaseShop s;
    long draft;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "purchase-lock-order");
      draft =
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), "draft");
    }
    BlockedRequest.whileHeld(
            source, holder -> ordered(holder, draft), true, () -> PurchaseApi.placeOrder(draft, 1))
        .then()
        .statusCode(409)
        .body("detail", is("This purchase order is now ordered"));
  }

  // K4e
  @Test
  @TestSecurity(
      user = "purchase-lock-save",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-save")})
  void aSaveOfADraftWaitsForItsOrderAndIsRefused() throws Exception {
    PurchaseShop s;
    long draft;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "purchase-lock-save");
      draft =
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), "draft");
    }
    BlockedRequest.whileHeld(
            source,
            holder -> ordered(holder, draft),
            true,
            () -> PurchaseApi.saveOrder(draft, PurchaseApi.order(s.supplier(), s.tenSacks())))
        .then()
        .statusCode(409)
        .body("detail", is("This purchase order is now ordered"));
    PurchaseApi.readOrder(draft).then().body("revision", is(1));
  }

  /** What saving a product on another unit does, while the transaction stays open. */
  private static void onUnit(Connection holder, long product, long unit) throws SQLException {
    TestSql.rows(holder, "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE", product);
    TestSql.execute(holder, "UPDATE product SET unit_id = ? WHERE id = ?", unit, product);
    TestSql.execute(
        holder,
        "UPDATE selling_unit SET unit_id = ? WHERE contains = 1 AND variant_id IN (SELECT id FROM"
            + " product_variant WHERE product_id = ?)",
        unit,
        product);
  }

  // K3e
  @Test
  @TestSecurity(
      user = "purchase-lock-unit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-unit")})
  void aSaveWaitsForTheUnitOfAProductItAddsAndCapturesTheNewOne() throws Exception {
    PurchaseShop s;
    long draft;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "purchase-lock-unit");
      draft =
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), "draft");
    }
    BlockedRequest.whileHeld(
            source,
            holder -> onUnit(holder, s.shop().puto(), s.sack()),
            true,
            () ->
                PurchaseApi.saveOrder(
                    draft,
                    PurchaseApi.order(
                        s.supplier(),
                        PurchaseApi.line(s.shop().plain(), s.crate(), 2, "10", "5"))))
        .then()
        .statusCode(200)
        .body("lines.baseUnitName", contains("Sack"));
  }

  // K3e: in the other order, an edit and what holds the product first could wait for each other
  @Test
  @TestSecurity(
      user = "purchase-lock-edit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-edit")})
  void aSaveThatWaitsForAProductDoesNotHoldThePurchaseOrderYet() throws Exception {
    PurchaseShop s;
    long draft;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "purchase-lock-edit");
      draft =
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), "draft");
    }
    BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.rows(
                    holder,
                    "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE",
                    s.flour().product()),
            holder ->
                assertEquals(
                    1,
                    TestSql.rows(
                            holder,
                            "SELECT id FROM purchase_order WHERE id = ? FOR UPDATE SKIP LOCKED",
                            draft)
                        .size(),
                    "the purchase order is held before the product"),
            true,
            List.of(
                () -> PurchaseApi.saveOrder(draft, PurchaseApi.order(s.supplier(), s.tenSacks()))))
        .getFirst()
        .then()
        .statusCode(200)
        .body("revision", is(2));
  }

  // K3
  @Test
  @TestSecurity(
      user = "purchase-lock-unit-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-unit-new")})
  void aNewPurchaseOrderWaitsForTheUnitOfItsProductAndCapturesTheNewOne() throws Exception {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "purchase-lock-unit-new");
    }
    BlockedRequest.whileHeld(
            source,
            holder -> onUnit(holder, s.shop().puto(), s.sack()),
            true,
            () ->
                PurchaseApi.createOrder(
                    PurchaseApi.order(
                        s.supplier(),
                        PurchaseApi.line(s.shop().plain(), s.crate(), 2, "10", "5"))))
        .then()
        .statusCode(201)
        .body("lines.baseUnitName", contains("Sack"));
  }

  // K3
  @Test
  @TestSecurity(
      user = "purchase-lock-unit-save",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-unit-save")})
  void aUnitChangeWaitsForThePurchaseOrderThatTakesItsProductAndIsRefused() throws Exception {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "purchase-lock-unit-save");
    }
    BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(
                  holder, "SELECT id FROM product WHERE id = ? FOR SHARE", s.shop().puto());
              PurchaseFixtures.order(
                  holder, s.tenant(), s.supplier(), s.shop().plain(), "draft");
            },
            true,
            () ->
                ProductUnitApiTest.save(
                    s.shop().puto(),
                    ProductUnitApiTest.change("Puto", ProductUnitApiTest.by(s.sack()), "0")))
        .then()
        .statusCode(409)
        .body("detail", is("Unit cannot change once the product is on a purchase order"));
  }
}
