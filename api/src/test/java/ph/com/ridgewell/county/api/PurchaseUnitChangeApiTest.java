package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.by;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.change;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.save;
import static ph.com.ridgewell.county.api.PurchaseApi.line;
import static ph.com.ridgewell.county.api.PurchaseApi.order;
import static ph.com.ridgewell.county.api.PurchaseApi.orderId;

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

/** A purchase order's line contains so much of its product's unit, which then stays (plan PI14, N1). */
@QuarkusTest
class PurchaseUnitChangeApiTest {
  private static final String BOUGHT = "Unit cannot change once the product is on a purchase order";

  @Inject AgroalDataSource source;

  private PurchaseShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PurchaseShop.make(c, subject);
    }
  }

  private List<Object> stored(PurchaseShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      var stored = s.stored(c);
      stored.addAll(s.shop().stored(c));
      return stored;
    }
  }

  private static void conflict(Response response, String detail) {
    response.then().statusCode(409).body("detail", is(detail));
  }

  // N1
  @Test
  @TestSecurity(
      user = "purchase-unit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-unit")})
  void aProductOnAPurchaseOrderKeepsItsUnitWhateverBecomesOfIt() throws SQLException {
    var s = shop("purchase-unit");
    long puto = s.shop().puto();
    save(puto, change("Puto", by(s.kilo()), "0")).then().statusCode(200);
    save(puto, change("Puto", by(s.pack()), "0")).then().statusCode(200);
    long draft =
        orderId(order(s.supplier(), s.tenSacks(), line(s.shop().plain(), s.crate(), 24, "2", "5")));
    var before = stored(s);
    conflict(save(puto, change("Puto Special", by(s.kilo()), "0")), BOUGHT);
    conflict(save(s.flour().product(), change("Flour", by(s.pack()), "0")), BOUGHT);
    assertEquals(before, stored(s));
    save(puto, change("Puto Special", by(s.pack()), "0")).then().statusCode(200);
    PurchaseApi.cancelOrder(draft).then().statusCode(200);
    conflict(save(puto, change("Puto Special", by(s.kilo()), "0")), BOUGHT);
    // What no purchase order has is not held by another product's.
    save(s.shop().longganisa(), change("Longganisa", by(s.pack()), "0")).then().statusCode(200);
  }

  // N1
  @Test
  @TestSecurity(
      user = "purchase-unit-reasons",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-unit-reasons")})
  void theOlderReasonsAreGivenFirst() throws SQLException {
    var s = shop("purchase-unit-reasons");
    long puto = s.shop().puto();
    orderId(
        order(
            s.supplier(),
            line(s.shop().small(), s.pack(), 1, "2", "5"),
            line(s.shop().plain(), s.pack(), 1, "2", "5")));
    conflict(
        save(s.shop().tocino(), change("Tocino", by(s.kilo()), "0")),
        "Base unit cannot change while the product has bigger selling units");
    conflict(save(puto, change("Puto", by(s.kilo()), "0")), BOUGHT);
    try (Connection c = source.getConnection()) {
      RecipeShop.recipe(c, s.shop().plain(), "10", RecipeShop.part(s.flour().variant(), "2"));
    }
    conflict(
        save(puto, change("Puto", by(s.kilo()), "0")),
        "Unit cannot change while a recipe makes or uses this product");
    StockApi.start(puto, StockApi.opening(s.shop().plain(), "5", "0")).then().statusCode(200);
    conflict(
        save(puto, change("Puto", by(s.kilo()), "0")),
        "Unit cannot change once stock has been counted");
    try (Connection c = source.getConnection()) {
      s.shop().order(c, "cancelled", StockShop.line(s.shop().putoPack(), "1"));
    }
    conflict(save(puto, change("Puto", by(s.kilo()), "0")), "Unit cannot change after ordering");
  }
}
