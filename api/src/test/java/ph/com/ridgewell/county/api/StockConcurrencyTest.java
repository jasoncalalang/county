package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.StockApi.opening;
import static ph.com.ridgewell.county.api.StockShop.line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Two that move one stock at once, on real locks (plan PI11, K1 to K8). */
@QuarkusTest
class StockConcurrencyTest {
  @Inject AgroalDataSource source;

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  /** Holds a variant's level for writing, as every action that moves it does. */
  private static void hold(Connection c, long variant) throws SQLException {
    TestSql.one(c, "SELECT id FROM stock_level WHERE variant_id = ? FOR NO KEY UPDATE", variant);
  }

  // K7
  @Test
  @TestSecurity(
      user = "stock-start-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-waits")})
  void aStartThatWaitedForADeliveryIsRefusedByThePromiseItSaw() throws Exception {
    var s = shop("stock-start-waits");
    long order;
    try (Connection c = source.getConnection()) {
      order = s.order(c, "confirmed", line(s.putoPack(), "20"));
    }
    var before = stored(s);
    BlockedRequest.Held delivering =
        c -> {
          TestSql.one(c, "SELECT id FROM sales_order WHERE id = ? FOR NO KEY UPDATE", order);
          hold(c, s.plain());
          TestSql.execute(c, "UPDATE sales_order SET status = 'delivered' WHERE id = ?", order);
        };

    BlockedRequest.whileHeld(
            source,
            delivering,
            true,
            () -> StockApi.start(s.puto(), opening(s.plain(), "50", "20")))
        .then()
        .statusCode(409)
        .body("detail", is("Orders changed while you were counting"));

    assertEquals(before, stored(s));
  }

  // K7
  @Test
  @TestSecurity(
      user = "stock-start-undone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-undone")})
  void aStartThatWaitedForADeliveryThatFailedGoesThrough() throws Exception {
    var s = shop("stock-start-undone");
    long order;
    try (Connection c = source.getConnection()) {
      order = s.order(c, "confirmed", line(s.putoPack(), "20"));
    }
    BlockedRequest.Held delivering =
        c -> {
          hold(c, s.plain());
          TestSql.execute(c, "UPDATE sales_order SET status = 'delivered' WHERE id = ?", order);
        };
    BlockedRequest.whileHeld(
            source,
            delivering,
            false,
            () -> StockApi.start(s.puto(), opening(s.plain(), "50", "20")))
        .then()
        .statusCode(200)
        .body("variants[0].available", is(30));
  }

  // A delivery reads whether a product is tracked once it holds the levels, and no product.
  @Test
  @TestSecurity(
      user = "stock-stop-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-stop-waits")})
  void aStopWaitsForWhoeverMovesTheStock() throws Exception {
    var s = shop("stock-stop-waits");
    StockApi.start(s.puto(), opening(s.plain(), "5", "0")).then().statusCode(200);
    BlockedRequest.whileHeld(
            source, c -> hold(c, s.plain()), true, () -> StockApi.stop(s.puto()))
        .then()
        .statusCode(200)
        .body("tracked", is(false));
  }
}
