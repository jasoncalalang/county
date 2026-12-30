package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PurchaseApi.cancelOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.closeOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.order;
import static ph.com.ridgewell.county.api.PurchaseApi.orderId;
import static ph.com.ridgewell.county.api.PurchaseApi.orderedId;
import static ph.com.ridgewell.county.api.PurchaseApi.orders;
import static ph.com.ridgewell.county.api.PurchaseApi.saveSupplier;
import static ph.com.ridgewell.county.api.PurchaseApi.supplier;
import static ph.com.ridgewell.county.api.PurchaseApi.with;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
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

/** The purchase orders of a business, and what it last bought of a supplier (plan PI14, P10, P11). */
@QuarkusTest
class PurchaseOrderListApiTest {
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

  private PurchaseShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PurchaseShop.make(c, subject);
    }
  }

  // P10
  @Test
  @TestSecurity(
      user = "po-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-list")})
  void theListComesNewestFirstByThePage() throws SQLException {
    var s = shop("po-list");
    orders("").then().statusCode(200).body("items", hasSize(0)).body("nextCursor", nullValue());
    for (int i = 0; i < 4; i++) orderId(order(s.supplier(), s.tenSacks()));
    orderId(with(order(s.supplier(), s.tenSacks()), "expectedOn", "2027-01-12"));
    var first =
        orders("limit=2")
            .then()
            .statusCode(200)
            .body("items.number", contains(5, 4))
            .body("items.status", contains("draft", "draft"))
            .body("items.supplierName", contains("Acme", "Acme"))
            .body("items.expectedOn", contains("2027-01-12", null))
            .body("items[0].createdAt", is("2027-01-05T02:00:00Z"))
            .extract()
            .jsonPath();
    assertEquals(
        Set.of("id", "number", "status", "supplierName", "expectedOn", "total", "createdAt"),
        first.getMap("items[0]").keySet());
    assertEquals(
        0, new BigDecimal("12505").compareTo(first.getObject("items[0].total", BigDecimal.class)));
    var second =
        orders("limit=2&after=" + first.getString("nextCursor"))
            .then()
            .statusCode(200)
            .body("items.number", contains(3, 2))
            .extract()
            .jsonPath();
    orders("limit=2&after=" + second.getString("nextCursor"))
        .then()
        .statusCode(200)
        .body("items.number", contains(1))
        .body("nextCursor", nullValue());
  }

  // P10
  @Test
  @TestSecurity(
      user = "po-list-status",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-list-status")})
  void theListIsOfOneStatusAndNamesTheSupplierAsThePurchaseOrderDoes() throws SQLException {
    var s = shop("po-list-status");
    orderId(order(s.supplier(), s.tenSacks()));
    orderedId(order(s.supplier(), s.tenSacks()));
    closeOrder(orderedId(order(s.supplier(), s.tenSacks()))).then().statusCode(200);
    cancelOrder(orderId(order(s.supplier(), s.tenSacks()))).then().statusCode(200);
    cancelOrder(orderedId(order(s.supplier(), s.tenSacks()))).then().statusCode(200);
    saveSupplier(s.supplier(), supplier("Bayan Mills")).then().statusCode(200);
    orders("")
        .then()
        .body("items.number", contains(5, 4, 3, 2, 1))
        .body("items.status", contains("cancelled", "cancelled", "closed", "ordered", "draft"))
        .body(
            "items.supplierName", contains("Acme", "Bayan Mills", "Acme", "Acme", "Bayan Mills"));
    var ofStatus =
        Map.of(
            "draft", List.of(1), "ordered", List.of(2), "closed", List.of(3), "cancelled",
            List.of(5, 4));
    for (var each : ofStatus.entrySet())
      assertEquals(
          each.getValue(),
          orders("status=" + each.getKey())
              .then()
              .statusCode(200)
              .extract()
              .jsonPath()
              .getList("items.number"));
    var cursor =
        orders("status=cancelled&limit=1").then().extract().jsonPath().getString("nextCursor");
    orders("status=cancelled&limit=1&after=" + cursor)
        .then()
        .body("items.number", contains(4))
        .body("nextCursor", nullValue());
  }

  // P10
  @Test
  @TestSecurity(
      user = "po-list-cursor",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-list-cursor")})
  void noOtherListTakesACursorOfThisOneNorThisOneTheirs() throws SQLException {
    var s = shop("po-list-cursor");
    for (int i = 0; i < 2; i++) {
      orderId(order(s.supplier(), s.tenSacks()));
      try (Connection c = source.getConnection()) {
        RecipeShop.run(c, s.shop().small(), AuditRows.owner(c, s.tenant()), "5");
      }
    }
    String own = next("/api/purchase-orders");
    for (String other : List.of("/api/products", "/api/resellers", "/api/production-runs")) {
      refused("/api/purchase-orders", next(other));
      refused(other, own);
    }
    page("/api/purchase-orders", own).then().statusCode(200);
  }

  private static io.restassured.response.Response page(String path, String after) {
    return given().basePath("").queryParam("after", after).get(path);
  }

  private static String next(String path) {
    return given()
        .basePath("")
        .get(path + "?limit=1")
        .then()
        .statusCode(200)
        .body("nextCursor", not(nullValue()))
        .extract()
        .jsonPath()
        .getString("nextCursor");
  }

  private static void refused(String path, String after) {
    page(path, after).then().statusCode(422).body("errors", hasKey("after"));
  }
}
