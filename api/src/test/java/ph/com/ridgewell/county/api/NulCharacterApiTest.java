package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * PostgreSQL cannot store a NUL character in text, so one in a free-text field would be a server
 * error. Bad input is a 422 on its field, never a 500.
 */
@QuarkusTest
class NulCharacterApiTest {
  /** The JSON escape of NUL: the server decodes it to the character itself. */
  private static final String NUL = "\\u0000";

  private static final String MESSAGE = "Remove characters that cannot be stored";

  @Inject AgroalDataSource source;

  private Shop shop(String subject) throws SQLException {
    try (var c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  private static void refused(Response response, String field) {
    response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", hasKey(field))
        .body("errors.'" + field + "'", is(MESSAGE));
  }

  private static Response json(String method, String path, String body) {
    var request = given().basePath("").contentType("application/json").body(body);
    return switch (method) {
      case "POST" -> request.post(path);
      default -> request.put(path);
    };
  }

  @Test
  @TestSecurity(
      user = "nul-place",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-place")})
  void anOrderNoteWithANulCharacterIsRefusedOnTheNote() throws SQLException {
    Shop s = shop("nul-place");
    refused(
        json(
            "POST",
            "/api/order/" + s.rosaToken() + "/orders",
            "{\"lines\":[{" + baseOf(s.ham()) + ",\"quantity\":1}],\"note\":\"x" + NUL
                + "y\",\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}"),
        "note");
  }

  @Test
  @TestSecurity(
      user = "nul-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-quote")})
  void aQuoteNoteWithANulCharacterIsRefusedOnTheNote() throws SQLException {
    Shop s = shop("nul-quote");
    refused(
        json(
            "POST",
            "/api/quotes",
            "{\"resellerId\":" + s.rosa() + ",\"lines\":[{" + baseOf(s.ham())
                + ",\"quantity\":1}],\"note\":\"x" + NUL + "y\",\"expiresOn\":\""
                + LocalDate.now().plusDays(3) + "\"}"),
        "note");
  }

  @Test
  @TestSecurity(
      user = "nul-report",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-report")})
  void aReportNoteAndAResolutionNoteWithANulCharacterAreRefusedOnTheNote() throws SQLException {
    Shop s = shop("nul-report");
    Order o;
    Order resolving;
    try (var c = source.getConnection()) {
      o = delivered(c, s, s.rosa(), ham(s, "10"));
      resolving = delivered(c, s, s.rosa(), ham(s, "10"));
    }
    String line = line(s.ham(), "8");
    String nul = "x" + NUL + "y";

    refused(fileAsReseller(s.rosaToken(), o.id(), body(UUID.randomUUID(), nul, line)), "note");
    refused(fileAsOwner(o.id(), body(UUID.randomUUID(), nul, line)), "note");
    try (var c = source.getConnection()) {
      org.junit.jupiter.api.Assertions.assertEquals(
          0, DiscrepancyFixtures.reports(c, s.tenant(), o.id()));
    }

    fileAsReseller(s.rosaToken(), resolving.id(), body(line)).then().statusCode(201);
    for (String action : new String[] {"approve", "decline"})
      refused(resolveAsOwner(resolving.id(), action, "{\"note\":\"" + nul + "\"}"), "note");
    Order byOwner;
    try (var c = source.getConnection()) {
      byOwner = delivered(c, s, s.rosa(), ham(s, "10"));
    }
    fileAsOwner(byOwner.id(), body(line)).then().statusCode(201);
    for (String action : new String[] {"approve", "decline"})
      refused(
          resolveAsReseller(s.rosaToken(), byOwner.id(), action, "{\"note\":\"" + nul + "\"}"),
          "note");
    readAsOwner(resolving.id()).then().body("status", is("open"));
    readAsOwner(byOwner.id()).then().body("status", is("open"));
  }

  private static final String BAD = "A" + NUL + "B";
  private static final String DAYS = "\"cutoff\":\"16:00\",\"deliveryDays\":[1,2]";

  // Plan PI15, B-BR3
  @Test
  @TestSecurity(
      user = "nul-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-branch")})
  void aBranchNameWithANulCharacterIsRefusedOnTheName() {
    business();
    refused(json("POST", "/api/branches", "{\"name\":\"" + BAD + "\"}"), "name");
    refused(
        json(
            "PUT",
            "/api/branches/" + BranchApi.list().path("[0].id"),
            "{\"name\":\"" + BAD + "\"," + DAYS + "}"),
        "name");
  }

  private static void business() {
    json("POST", "/api/tenants", "{\"name\":\"Nena\"," + DAYS + "}").then().statusCode(201);
  }

  @Test
  @TestSecurity(
      user = "nul-business",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-business")})
  void aBusinessNameWithANulCharacterIsRefusedOnTheName() {
    refused(json("POST", "/api/tenants", "{\"name\":\"" + BAD + "\"," + DAYS + "}"), "name");
    business();
    refused(json("PUT", "/api/settings", "{\"name\":\"" + BAD + "\"," + DAYS + "}"), "name");
  }

  @Test
  @TestSecurity(
      user = "nul-product",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-product")})
  void aProductNameWithANulCharacterIsRefusedOnTheName() {
    business();
    String rest = "," + inUnit("pack") + ",\"price\":120}";
    refused(json("POST", "/api/products", "{\"name\":\"" + BAD + "\"" + rest), "name");
    refused(
        json(
            "POST",
            "/api/products/not-for-sale",
            "{\"name\":\"" + BAD + "\"," + inUnit("kg") + "}"),
        "name");
    long product =
        json("POST", "/api/products", "{\"name\":\"Ham\"" + rest)
            .then().statusCode(201).extract().jsonPath().getLong("id");
    String saved = "{\"name\":\"" + BAD + "\"," + inUnit("pack") + "}";
    refused(json("PUT", "/api/products/" + product, saved), "name");
  }

  @Test
  @TestSecurity(
      user = "nul-variant",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-variant")})
  void aVariantsLabelWithANulCharacterIsRefusedOnTheLabel() {
    business();
    long product =
        json("POST", "/api/products", "{\"name\":\"Ham\"," + inUnit("pack") + ",\"price\":120}")
            .then().statusCode(201).extract().jsonPath().getLong("id");
    refused(
        json(
            "POST",
            "/api/products/" + product + "/variants",
            "{\"label\":\"" + BAD + "\",\"price\":120}"),
        "label");
    refused(
        json(
            "PUT",
            "/api/products/" + product + "/variants/" + CatalogFixtures.firstVariant(product),
            "{\"label\":\"" + BAD + "\",\"active\":true}"),
        "label");
  }

  @Test
  @TestSecurity(
      user = "nul-stock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-stock")})
  void theNoteOfAStockMovementWithANulCharacterIsRefusedOnTheNote() throws SQLException {
    Shop s = shop("nul-stock");
    long variant = CatalogFixtures.firstVariant(s.ham());
    refused(
        StockApi.adjust(variant, StockApi.adjustment("received", "5", BAD, UUID.randomUUID())),
        "note");
    refused(
        StockApi.count(variant, StockApi.counted("5", "0", BAD, UUID.randomUUID())), "note");
  }

  // Plan PI12, G3
  @Test
  @TestSecurity(
      user = "nul-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-lot")})
  void theCodeAndTheNoteOfALotWithANulCharacterAreRefused() throws SQLException {
    long variant = CatalogFixtures.firstVariant(shop("nul-lot").ham());
    refused(LotApi.receive(variant, "received", "5", BAD, null), "code");
    refused(
        LotApi.receive(
            variant, LotApi.receipt("received", "5", "A1", null, BAD, UUID.randomUUID())),
        "note");
    refused(LotApi.sort(variant, "5", BAD, null), "code");
    refused(
        LotApi.sort(variant, LotApi.sorting("5", "A1", null, BAD, UUID.randomUUID())), "note");
    long lot;
    try (var c = source.getConnection()) {
      lot = StockShop.lot(c, variant, "A1", null, "5");
    }
    refused(LotApi.correct(lot, BAD, null), "code");
    refused(
        LotApi.remove(lot, StockApi.adjustment("lost", "1", BAD, UUID.randomUUID())), "note");
    refused(LotApi.count(lot, StockApi.counted("5", "5", BAD, UUID.randomUUID())), "note");
  }

  @Test
  @TestSecurity(
      user = "nul-reseller",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-reseller")})
  void aResellerNameWithANulCharacterIsRefusedOnTheName() {
    business();
    String rest = ",\"mobile\":\"09171230001\"}";
    refused(json("POST", "/api/resellers", "{\"name\":\"" + BAD + "\"" + rest), "name");
    long reseller =
        json("POST", "/api/resellers", "{\"name\":\"Rosa\"" + rest)
            .then().statusCode(201).extract().jsonPath().getLong("id");
    refused(
        json("PUT", "/api/resellers/" + reseller, "{\"name\":\"" + BAD + "\"" + rest), "name");
  }

  @Test
  @TestSecurity(
      user = "nul-tier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-tier")})
  void aPriceTierNameWithANulCharacterIsRefusedOnTheName() {
    business();
    refused(json("POST", "/api/price-tiers", "{\"name\":\"" + BAD + "\"}"), "name");
    long tier =
        json("POST", "/api/price-tiers", "{\"name\":\"Gold\"}")
            .then().statusCode(201).extract().jsonPath().getLong("id");
    refused(json("PUT", "/api/price-tiers/" + tier, "{\"name\":\"" + BAD + "\"}"), "name");
  }

  @Test
  @TestSecurity(
      user = "nul-mobile",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-mobile")})
  void aMobileNumberWithANulCharacterIsNotAServerError() {
    json("POST", "/api/tenants", "{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1]}")
        .then()
        .statusCode(201);
    json("POST", "/api/resellers", "{\"name\":\"Rosa\",\"mobile\":\"0917" + NUL + "1230001\"}")
        .then()
        .statusCode(422)
        .body("errors", hasKey("mobile"));
  }

  // Plan PI13, B10
  @Test
  @TestSecurity(
      user = "nul-run",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-run")})
  void theLotCodeOfARunWithANulCharacterIsRefusedOnTheCode() throws SQLException {
    Shop s = shop("nul-run");
    long variant;
    try (var c = source.getConnection()) {
      variant = CatalogFixtures.firstVariant(c, s.ham());
    }
    refused(
        ProductionApi.record(
            ProductionApi.and(
                ProductionApi.made(variant, "5"), "lotCode", "\"x" + NUL + "y\"")),
        "lotCode");
  }

  // Plan PI14, S3
  @Test
  @TestSecurity(
      user = "nul-supplier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-supplier")})
  void aSupplierWithANulCharacterIsRefusedOnThatField() throws SQLException {
    business();
    long id = PurchaseApi.supplierId("Acme");
    for (String field : new String[] {"name", "contactName", "address", "note"}) {
      String body =
          field.equals("name")
              ? "{\"name\":\"" + BAD + "\"}"
              : "{\"name\":\"Bayan\",\"" + field + "\":\"" + BAD + "\"}";
      refused(json("POST", "/api/suppliers", body), field);
      refused(json("PUT", "/api/suppliers/" + id, body), field);
    }
    for (String field : new String[] {"mobile", "email"}) {
      String body = "{\"name\":\"Bayan\",\"" + field + "\":\"" + BAD + "\"}";
      json("POST", "/api/suppliers", body)
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains(field));
    }
    PurchaseApi.suppliers().then().body("name", contains("Acme"));
  }

  // Plan PI14, P2
  @Test
  @TestSecurity(
      user = "nul-purchase",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-purchase")})
  void aPurchaseOrderWithANulCharacterInItsNoteIsRefusedOnTheNote() throws SQLException {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "nul-purchase");
    }
    String good =
        "{\"supplierId\":"
            + s.supplier()
            + ",\"idempotencyKey\":\""
            + java.util.UUID.randomUUID()
            + "\",\"lines\":[{\"variantId\":"
            + s.flour().variant()
            + ",\"unitId\":"
            + s.sack()
            + ",\"contains\":25,\"quantity\":10,\"cost\":5}],\"note\":\"";
    refused(json("POST", "/api/purchase-orders", good + BAD + "\"}"), "note");
    json("POST", "/api/purchase-orders", good + "x\"}").then().statusCode(201);
  }

  // Plan PI14, C5
  @Test
  @TestSecurity(
      user = "nul-receipt-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-receipt-lot")})
  void theLotCodeOfAReceiptWithANulCharacterIsRefusedOnTheCodeOfItsLine() throws SQLException {
    long order;
    long line;
    try (Connection c = source.getConnection()) {
      var s = PurchaseShop.make(c, "nul-receipt-lot");
      StockShop.track(c, s.flour().variant(), "0");
      StockShop.lots(c, s.flour().product());
      order =
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), "ordered");
      line = PurchaseFixtures.lineOf(c, order);
    }
    String good =
        "{\"idempotencyKey\":\""
            + java.util.UUID.randomUUID()
            + "\",\"lines\":[{\"lineId\":"
            + line
            + ",\"baseQuantity\":5,\"expectedReceived\":0,\"lotCode\":\"";
    String path = "/api/receiving/" + order + "/receipts";
    refused(json("POST", path, good + BAD + "\"}]}"), "lines[0].lotCode");
    json("POST", path, good + "A1\"}]}").then().statusCode(201);
  }

  // Plan PI14, C7
  @Test
  @TestSecurity(
      user = "nul-receipt",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-receipt")})
  void aReceiptWithANulCharacterInItsReferenceIsRefusedOnTheReference() throws SQLException {
    long order;
    long line;
    try (Connection c = source.getConnection()) {
      var s = PurchaseShop.make(c, "nul-receipt");
      order =
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), "ordered");
      line = PurchaseFixtures.lineOf(c, order);
    }
    String good =
        "{\"idempotencyKey\":\""
            + java.util.UUID.randomUUID()
            + "\",\"lines\":[{\"lineId\":"
            + line
            + ",\"baseQuantity\":5,\"expectedReceived\":0}],\"reference\":\"";
    String path = "/api/receiving/" + order + "/receipts";
    refused(json("POST", path, good + BAD + "\"}"), "reference");
    json("POST", path, good + "x\"}").then().statusCode(201);
  }

  @Test
  @TestSecurity(
      user = "nul-transfer",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-transfer")})
  void theNoteOfATransferWithANulCharacterIsRefusedOnTheNote() throws SQLException {
    long main;
    long cebu;
    long variant;
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, "nul-transfer");
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      variant = s.small();
      BranchFixtures.stock(c, main, variant, "5");
    }
    refused(
        TransferApi.send(
            TransferApi.body(main, cebu, UUID.randomUUID(), TransferApi.line(variant, "1"))
                .replaceFirst("\\{", "{\"note\":\"x\\" + NUL + "y\",")),
        "note");
  }

  @Test
  @TestSecurity(
      user = "nul-payment",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-payment")})
  void theReferenceAndTheNoteOfAPaymentWithANulCharacterAreRefused() throws SQLException {
    long rosa;
    try (Connection c = source.getConnection()) {
      rosa = PaymentShop.make(c, "nul-payment").rosa().id();
    }
    for (String field : new String[] {"reference", "note"})
      refused(
          PaymentApi.record(
              rosa, PaymentApi.with(PaymentApi.payment("1"), field, "\"x" + NUL + "y\"")),
          field);
  }

  @Test
  @TestSecurity(
      user = "nul-void",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-void")})
  void theReasonOfAVoidWithANulCharacterIsRefusedOnTheReason() throws SQLException {
    long payment;
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, "nul-void");
      payment =
          PaymentFixtures.payment(c, s.tenant(), s.rosa().id(), "100", PaymentShop.TODAY);
    }
    refused(PaymentApi.voided(payment, "\"x" + NUL + "y\""), "reason");
  }

  // Plan PI17, A-V1. The form of a key has no place for it, so the form is what refuses it.
  @Test
  @TestSecurity(
      user = "nul-online",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "nul-online")})
  void aPayMongoKeyWithANulCharacterIsRefusedOnTheKey() {
    business();
    OnlineApi.connect(OnlineApi.testKey('n') + NUL)
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", hasKey("secretKey"));
  }
}
