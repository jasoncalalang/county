package ph.com.ridgewell.county.api;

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
import java.util.List;
import java.util.UUID;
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

  /** Holds a branch and all that is at it and closes it, as a close does. */
  private static BlockedRequest.Held closing(long tenant, long branch) {
    return holder -> {
      business(tenant).work(holder);
      TestSql.rows(
          holder,
          "SELECT id FROM stock_level WHERE branch_id = ? ORDER BY id FOR UPDATE",
          branch);
      BranchFixtures.close(holder, branch);
    };
  }

  // B-K1, second half, and the first of B-PR3
  @Test
  @TestSecurity(
      user = "branch-closed-first",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-closed-first")})
  void whatMovesTheStockOfABranchThatIsClosingWaitsAndIsRefused() throws Exception {
    StockShop s;
    long cebu;
    List<Object> before;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-closed-first");
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.stock(c, cebu, s.loose(), "0");
      before = ProductionApi.stored(c, s);
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            closing(s.tenant(), cebu),
            true,
            List.of(
                () ->
                    StockApi.adjust(
                        s.loose(),
                        StockApi.at(
                            cebu,
                            StockApi.adjustment("received", "2", null, UUID.randomUUID()))),
                () ->
                    ProductionApi.record(
                        StockApi.at(cebu, ProductionApi.made(s.loose(), "2")))));
    assertEquals(
        List.of("409 This branch is closed", "409 This branch is closed"),
        answers.stream().map(BranchConcurrencyTest::said).toList());
    try (Connection c = source.getConnection()) {
      assertEquals(before, ProductionApi.stored(c, s));
    }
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

  /** Holds a reseller and their business, as a move does, and puts the reseller at a branch. */
  private static BlockedRequest.Held moving(StockShop s, long branch) {
    return holder -> {
      TestSql.rows(holder, "SELECT id FROM reseller WHERE id = ? FOR UPDATE", s.rosa());
      TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR SHARE", s.tenant());
      BranchFixtures.move(holder, s.rosa(), branch);
    };
  }

  // B-K3
  @Test
  @TestSecurity(
      user = "branch-close-move",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-close-move")})
  void aMoveIntoABranchThatIsClosingWaitsAndIsRefused() throws Exception {
    StockShop s;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-close-move");
      cebu = BranchFixtures.cebu(c, s.tenant());
    }
    BlockedRequest.whileHeld(
            source, closing(s.tenant(), cebu), true, () -> BranchApi.move(s.rosa(), cebu))
        .then()
        .statusCode(422)
        .body("errors.branchId", is("This branch is closed"));
    try (Connection c = source.getConnection()) {
      assertEquals(
          BranchFixtures.first(c, s.tenant()), BranchFixtures.branchOf(c, "reseller", s.rosa()));
    }
  }

  // B-K3
  @Test
  @TestSecurity(
      user = "branch-move-close",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-move-close")})
  void aCloseWaitsForAMoveIntoTheBranchAndThenSeesTheReseller() throws Exception {
    StockShop s;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-move-close");
      cebu = BranchFixtures.cebu(c, s.tenant());
    }
    assertEquals(
        "409 This branch still has resellers: move them to another branch first",
        said(BlockedRequest.whileHeld(source, moving(s, cebu), true, () -> BranchApi.close(cebu))));
  }

  // B-K5
  @Test
  void anOrderPlacedWhileItsResellerMovesIsAtTheNewBranch() throws Exception {
    StockShop s;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-move-order-" + UUID.randomUUID());
      cebu = BranchFixtures.cebu(c, s.tenant());
    }
    long order =
        BlockedRequest.whileHeld(
                source,
                moving(s, cebu),
                true,
                () ->
                    ClockFixtures.json()
                        .body(
                            "{\"lines\":[{\"sellingUnitId\":"
                                + s.smallPack()
                                + ",\"quantity\":1}],\"idempotencyKey\":\""
                                + UUID.randomUUID()
                                + "\"}")
                        .post("/api/order/" + s.rosaToken() + "/orders"))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    try (Connection c = source.getConnection()) {
      assertEquals(cebu, BranchFixtures.branchOf(c, "sales_order", order));
    }
  }

  // B-PO2
  @Test
  @TestSecurity(
      user = "branch-close-buy",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-close-buy")})
  void aPurchaseOrderForABranchThatIsClosingWaitsAndIsRefused() throws Exception {
    BranchWrites writes;
    long cebu;
    List<Object> before;
    try (Connection c = source.getConnection()) {
      writes = BranchWrites.make(c, "branch-close-buy");
      cebu = BranchFixtures.cebu(c, writes.shop().tenant());
      before = writes.stored(c);
    }
    BlockedRequest.whileHeld(
            source,
            closing(writes.shop().tenant(), cebu),
            true,
            () -> named(writes, "purchase order").send(String.valueOf(cebu)))
        .then()
        .statusCode(422)
        .body("errors.branchId", is("This branch is closed"));
    try (Connection c = source.getConnection()) {
      assertEquals(before, writes.stored(c));
    }
  }

  private static BranchWrites.Write named(BranchWrites writes, String name) {
    return writes.all().stream().filter(w -> w.name().equals(name)).findFirst().orElseThrow();
  }

  // B-PR3, second half
  @Test
  @TestSecurity(
      user = "branch-add-run",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-add-run")})
  void aRunOfNoBranchThatWaitsWhileASecondIsAddedIsRefused() throws Exception {
    BranchWrites writes;
    long main;
    try (Connection c = source.getConnection()) {
      writes = BranchWrites.make(c, "branch-add-run");
      main = BranchFixtures.first(c, writes.shop().tenant());
    }
    BlockedRequest.whileHeld(
            source,
            holder -> {
              level(main, writes.shop().loose(), "7").work(holder);
              BranchFixtures.cebu(holder, writes.shop().tenant());
            },
            true,
            () -> named(writes, "made").sendWithoutBranch())
        .then()
        .statusCode(422)
        .body("errors.branchId", is("Choose a branch"));
    try (Connection c = source.getConnection()) {
      assertEquals(0, ProductionApi.runs(c, writes.shop().tenant()));
      assertEquals("7", BranchFixtures.onHand(c, main, writes.shop().loose()));
    }
  }

  /** The status of a refusal and what it says. */
  private static String said(Response answer) {
    return answer.statusCode() + " " + answer.path("detail");
  }
}
