package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Changes of a business's branches against one another and against what is at them (plan PI15). */
@QuarkusTest
class BranchConcurrencyTest {
  @Inject AgroalDataSource source;

  /** Holds the business, as whatever changes its branches does. */
  private static BlockedRequest.Held business(long tenant) {
    return holder ->
        TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant);
  }

  // B-K4
  @Test
  @TestSecurity(
      user = "branch-two-adds",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-two-adds")})
  void ofTwoAddsAtNineOpenBranchesOneIsRefused() throws Exception {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "branch-two-adds");
      BranchFixtures.open(c, tenant, List.of("B", "C", "D", "E", "F", "G", "H", "I"));
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            business(tenant),
            true,
            List.of(() -> BranchApi.add("Cebu"), () -> BranchApi.add("Davao")));
    assertEquals(
        List.of(201, 409), answers.stream().map(a -> a.statusCode()).sorted().toList());
    try (Connection c = source.getConnection()) {
      assertEquals(10, BranchFixtures.all(c, tenant).size());
    }
  }

  /** Holds the level of a variant at a branch and leaves it with this much. */
  private static BlockedRequest.Held level(long branch, long variant, String onHand) {
    return holder -> {
      long level = BranchFixtures.level(holder, branch, variant);
      TestSql.rows(holder, "SELECT id FROM stock_level WHERE id = ? FOR UPDATE", level);
      TestSql.execute(
          holder, "UPDATE stock_level SET on_hand = ?::numeric WHERE id = ?", onHand, level);
    };
  }

  // B-K1, first half
  @Test
  @TestSecurity(
      user = "branch-close-stock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-close-stock")})
  void aCloseWaitsForAMoveOfItsStockAndThenSeesIt() throws Exception {
    StockShop s;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-close-stock");
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.stock(c, cebu, s.small(), "0");
    }
    var answer =
        BlockedRequest.whileHeld(
            source, level(cebu, s.small(), "5"), true, () -> BranchApi.close(cebu));
    assertEquals(
        "409 This branch still has stock: bring every count and every lot to 0 first",
        said(answer));
  }

  // B-K2
  @Test
  @TestSecurity(
      user = "branch-close-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-close-order")})
  void aCloseWaitsForAPlacementAndThenSeesItsOrder() throws Exception {
    StockShop s;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-close-order");
      cebu = BranchFixtures.cebu(c, s.tenant());
    }
    var answer =
        BlockedRequest.whileHeld(
            source,
            holder -> {
              business(s.tenant()).work(holder);
              BranchFixtures.at(
                  holder,
                  "sales_order",
                  s.order(holder, "placed", StockShop.line(s.smallPack(), "1")),
                  cebu);
            },
            true,
            () -> BranchApi.close(cebu));
    assertEquals(
        "409 This branch still has open orders: deliver or cancel them first", said(answer));
  }

  /** The status of a refusal and what it says. */
  private static String said(Response answer) {
    return answer.statusCode() + " " + answer.path("detail");
  }
}
