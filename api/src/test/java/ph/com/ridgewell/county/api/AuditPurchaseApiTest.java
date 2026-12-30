package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PurchaseApi.acme;
import static ph.com.ridgewell.county.api.PurchaseApi.createSupplier;
import static ph.com.ridgewell.county.api.PurchaseApi.saveSupplier;
import static ph.com.ridgewell.county.api.PurchaseApi.with;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the audit log keeps of the suppliers and the purchase orders (plan PI14, S6 and P1). */
@QuarkusTest
class AuditPurchaseApiTest {
  private static final Instant AT = manila("2027-01-05T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  /** The changes of each entry of a business, oldest first. */
  private List<List<String>> changes(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      List<List<String>> changes = new ArrayList<>();
      for (var entry : AuditRows.entries(c, tenant))
        changes.add(AuditRows.changes(c, TestSql.id(entry)));
      return changes;
    }
  }

  private static ValidatableResponse log() {
    return given().basePath("").get("/api/audit-log?area=purchasing").then().statusCode(200);
  }

  // S6
  @Test
  @TestSecurity(
      user = "audit-supplier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-supplier")})
  void aSuppliersChangesAreRecordedWithoutWhatItIsCalledOrHowItIsReached() throws SQLException {
    long tenant = business("audit-supplier");
    clock.pin(AT);
    long id = createSupplier(acme()).then().statusCode(201).extract().jsonPath().getLong("id");
    saveSupplier(id, acme()).then().statusCode(200);
    saveSupplier(id, with(acme(), "name", "Bayan Mills")).then().statusCode(200);
    var bayan = with(acme(), "name", "Bayan Mills");
    saveSupplier(id, with(bayan, "mobile", "+639175550202")).then().statusCode(200);
    saveSupplier(id, with(with(bayan, "mobile", "+639175550202"), "active", false))
        .then()
        .statusCode(200);
    saveSupplier(id, with(bayan, "mobile", "not a number")).then().statusCode(422);
    assertEquals(
        List.of(
            List.of(),
            List.of("supplier_name null -> null"),
            List.of("supplier_contact null -> null"),
            List.of("active true -> false")),
        changes(tenant));
    try (Connection c = source.getConnection()) {
      for (var entry : AuditRows.entries(c, tenant)) {
        assertEquals(id, AuditRows.id(entry, "supplier_id"));
        assertEquals(AuditRows.owner(c, tenant), AuditRows.id(entry, "actor_user_id"));
        assertEquals(AT, AuditRows.instant(entry.get("at")));
      }
    }
    // Each entry has the name as it is now, and nothing else of the supplier.
    String page =
        log()
            .body(
                "items.action",
                contains(
                    "supplier_updated", "supplier_updated", "supplier_updated", "supplier_created"))
            .body(
                "items.supplierName",
                contains("Bayan Mills", "Bayan Mills", "Bayan Mills", "Bayan Mills"))
            .extract()
            .asString();
    for (String kept : List.of("Acme", "Maria", "555", "acme.example", "Mabini", "noon"))
      assertFalse(page.contains(kept), "the log has " + kept);
    given().basePath("").get("/api/audit-log?area=catalog").then().body("items", hasSize(0));
  }

  // P1
  @Test
  @TestSecurity(
      user = "audit-po",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-po")})
  void aPurchaseOrderIsRecordedByItsNumberAndNotByWhatItHolds() throws SQLException {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "audit-po");
    }
    clock.pin(AT);
    PurchaseApi.createOrder(PurchaseApi.order(s.supplier(), s.tenSacks())).then().statusCode(201);
    log()
        .body("items.action", contains("purchase_order_created"))
        .body("items.purchaseOrderNumber", contains(1))
        .body("items[0].supplierName", nullValue())
        .body("items[0].changes", hasSize(0));
    try (Connection c = source.getConnection()) {
      var entry = AuditRows.only(c, s.tenant());
      assertEquals(AT, AuditRows.instant(entry.get("at")));
      assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
    }
  }

  // P6
  @Test
  @TestSecurity(
      user = "audit-po-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-po-saved")})
  void aSavedDraftIsRecordedByItsNumber() throws SQLException {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "audit-po-saved");
    }
    long id = PurchaseApi.orderId(PurchaseApi.order(s.supplier(), s.tenSacks()));
    PurchaseApi.saveOrder(id, PurchaseApi.order(s.supplier(), s.tenSacks()))
        .then()
        .statusCode(200);
    log()
        .body("items.action", contains("purchase_order_updated", "purchase_order_created"))
        .body("items.purchaseOrderNumber", contains(1, 1))
        .body("items[0].changes", hasSize(0));
  }
}
