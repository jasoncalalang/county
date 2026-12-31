package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** What is on its way of a variant, beside what is on hand (plan PI14, O1). */
@QuarkusTest
class StockOnOrderApiTest {
  @Inject AgroalDataSource source;

  // O1
  @Test
  @TestSecurity(
      user = "on-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "on-order")})
  void whatIsStillToComeOfTheOrderedPurchaseOrdersIsOnOrder() throws SQLException {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "on-order");
      long small = s.shop().small();
      StockShop.track(c, small, "3");
      long actor = AuditRows.owner(c, s.tenant());
      TestSql.execute(
          c, "UPDATE stock_level SET reorder_point = 3 WHERE variant_id = ?", small);
      for (String status : new String[] {"draft", "closed", "cancelled"})
        PurchaseFixtures.order(c, s.tenant(), s.supplier(), small, status);
      // 10 with 4.5 received, 2 Case of 24, and 10 of which 12 came: 5.5, 48 and nothing.
      long part = PurchaseFixtures.order(c, s.tenant(), s.supplier(), small, "ordered");
      PurchaseFixtures.receipt(c, PurchaseFixtures.lineOf(c, part), actor, "3");
      PurchaseFixtures.receipt(c, PurchaseFixtures.lineOf(c, part), actor, "1.5");
      long cases = PurchaseFixtures.empty(c, s.tenant(), s.supplier(), "ordered");
      PurchaseFixtures.line(c, cases, small, s.crate(), 24, "2");
      PurchaseFixtures.line(c, cases, s.flour().variant(), s.sack(), 25, "10");
      long over = PurchaseFixtures.order(c, s.tenant(), s.supplier(), small, "ordered");
      PurchaseFixtures.receipt(c, PurchaseFixtures.lineOf(c, over), actor, "12");
    }
    StockApi.list("")
        .then()
        .statusCode(200)
        .body("items.variantLabel", contains("250 g", "500 g"))
        .body("items.onOrder", contains(53.5f, 0))
        // What is to come is not for sale yet.
        .body("items.available", contains(3, 0))
        .body("items.low", contains(true, false));
    StockApi.ofProduct(s.shop().tocino())
        .then()
        .statusCode(200)
        .body("variants.onOrder", contains(53.5f, 0));
    StockApi.ofProduct(s.flour().product())
        .then()
        .statusCode(200)
        .body("tracked", is(false))
        .body("variants.onOrder", contains(250));
  }

  // Plan PI15, A-P1
  @Test
  @TestSecurity(
      user = "on-order-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "on-order-branch")})
  void whatIsToComeToAnotherBranchIsNotOnOrderHere() throws SQLException {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "on-order-branch");
      long small = s.shop().small();
      StockShop.track(c, small, "3");
      long here = PurchaseFixtures.empty(c, s.tenant(), s.supplier(), "ordered");
      PurchaseFixtures.line(c, here, small, s.crate(), 24, "2");
      TestSql.execute(
          c,
          "UPDATE purchase_order SET branch_id = ? WHERE id = ?",
          BranchFixtures.cebu(c, s.tenant()),
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), small, "ordered"));
    }
    StockApi.list("").then().statusCode(200).body("items.onOrder", contains(48, 10, 0, 0));
    StockApi.ofProduct(s.shop().tocino())
        .then()
        .statusCode(200)
        .body("variants.onOrder", contains(48, 10, 0, 0));
  }
}
