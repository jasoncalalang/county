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
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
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

  /** What a start that has not committed yet has done to a product with one variant. */
  static BlockedRequest.Held starting(long product, long variant, String counted) {
    return c -> {
      TestSql.one(c, "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE", product);
      hold(c, variant);
      TestSql.execute(c, "UPDATE product SET stock_tracked = true WHERE id = ?", product);
      TestSql.execute(
          c, "UPDATE stock_level SET on_hand = ?::numeric WHERE variant_id = ?", counted, variant);
      TestSql.execute(
          c,
          "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,change,on_hand_after,reason,"
              + "actor_user_id,at) SELECT b.id, "
              + TestSql.firstBranch("b.id")
              + ", v.id, ?::numeric, ?::numeric, 'opening',"
              + " b.owner_user_id, now() FROM product_variant v JOIN business b ON b.id ="
              + " v.tenant_id WHERE v.id = ?",
          counted,
          counted,
          variant);
    };
  }

  /** Puto saved under another unit, while its tracking is being started. */
  private Response savedWhileStarting(StockShop s, boolean commit) throws Exception {
    long piece;
    try (Connection c = source.getConnection()) {
      piece = UnitFixtures.seeded(c, s.tenant(), "pc");
    }
    return BlockedRequest.whileHeld(
        source,
        starting(s.puto(), s.plain(), "12"),
        commit,
        () ->
            ProductUnitApiTest.save(
                s.puto(),
                ProductUnitApiTest.change("Puto", ProductUnitApiTest.by(piece), "0")));
  }

  // K8
  @Test
  @TestSecurity(
      user = "stock-unit-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-unit-waits")})
  void aUnitChangeThatWaitedForAStartIsRefused() throws Exception {
    savedWhileStarting(shop("stock-unit-waits"), true)
        .then()
        .statusCode(409)
        .body("detail", is("Unit cannot change once stock has been counted"));
  }

  // K8
  @Test
  @TestSecurity(
      user = "stock-unit-undone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-unit-undone")})
  void aUnitChangeThatWaitedForAStartThatFailedGoesThrough() throws Exception {
    savedWhileStarting(shop("stock-unit-undone"), false)
        .then()
        .statusCode(200)
        .body("unit", is("pc"));
  }

  // K5
  @Test
  @TestSecurity(
      user = "stock-adjust-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-waits")})
  void anAdjustmentWaitsForTheStartOfTheTracking() throws Exception {
    var s = shop("stock-adjust-waits");
    BlockedRequest.whileHeld(
            source,
            starting(s.puto(), s.plain(), "12"),
            true,
            () -> StockApi.adjust(s.plain(), "received", "5"))
        .then()
        .statusCode(201)
        .body("level.onHand", is(17));
  }

  // K5
  @Test
  @TestSecurity(
      user = "stock-adjust-undone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-undone")})
  void anAdjustmentThatWaitedForAStartThatFailedIsRefused() throws Exception {
    var s = shop("stock-adjust-undone");
    BlockedRequest.whileHeld(
            source,
            starting(s.puto(), s.plain(), "12"),
            false,
            () -> StockApi.adjust(s.plain(), "received", "5"))
        .then()
        .statusCode(409)
        .body("detail", is("Stock is not tracked for this product"));
  }

  // Two adjustments at once are both on the level.
  @Test
  @TestSecurity(
      user = "stock-adjust-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-two")})
  void anAdjustmentAddsToWhatTheOneBeforeItLeft() throws Exception {
    var s = shop("stock-adjust-two");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "10");
    }
    BlockedRequest.whileHeld(
            source,
            c -> {
              hold(c, s.plain());
              TestSql.execute(
                  c, "UPDATE stock_level SET on_hand = 3 WHERE variant_id = ?", s.plain());
            },
            true,
            () -> StockApi.adjust(s.plain(), "damaged", "2"))
        .then()
        .statusCode(201)
        .body("movement.onHandAfter", is(1));
  }

  // K4
  @Test
  @TestSecurity(
      user = "stock-adjust-twice",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-twice")})
  void oneAdjustmentSentTwiceAtOnceIsMadeOnce() throws Exception {
    var s = shop("stock-adjust-twice");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "10");
    }
    String body = StockApi.adjustment("received", "5", null, UUID.randomUUID());
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, s.plain()),
            true,
            List.of(
                () -> StockApi.adjust(s.plain(), body), () -> StockApi.adjust(s.plain(), body)));

    assertEquals(
        List.of(200, 201), answers.stream().map(Response::statusCode).sorted().toList());
    for (Response answer : answers)
      answer
          .then()
          .body("movement.id", is((int) answers.getFirst().path("movement.id")))
          .body("level.onHand", is(15));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("received 5 15"), StockShop.movements(c, s.plain()));
    }
  }

  // K4. The key is read under the level of one variant: used for another at that moment, it is
  // not seen, and its constraint refuses it.
  @Test
  @TestSecurity(
      user = "stock-key-two-variants",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-key-two-variants")})
  void oneKeySentToTwoVariantsAtOnceMovesOneOfThem() throws Exception {
    var s = shop("stock-key-two-variants");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.small(), "10");
      StockShop.track(c, s.plain(), "10");
    }
    UUID key = UUID.randomUUID();
    BlockedRequest.whileHeld(
            source,
            c -> {
              hold(c, s.small());
              TestSql.execute(
                  c, "UPDATE stock_level SET on_hand = 15 WHERE variant_id = ?", s.small());
              TestSql.execute(
                  c,
                  "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,change,on_hand_after,"
                      + "reason,actor_user_id,at,idempotency_key) SELECT id, "
                      + TestSql.firstBranch("business.id")
                      + ", ?, 5, 15, 'received',"
                      + " owner_user_id, now(), ? FROM business WHERE id = ?",
                  s.small(),
                  key,
                  s.tenant());
            },
            true,
            () -> StockApi.adjust(s.plain(), StockApi.adjustment("received", "5", null, key)))
        .then()
        .statusCode(409)
        .body("detail", is("A record with those details already exists"));

    StockApi.ofProduct(s.puto()).then().statusCode(200).body("variants[0].onHand", is(10));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("received 5 15"), StockShop.movements(c, s.small()));
      assertEquals(List.of(), StockShop.movements(c, s.plain()));
    }
  }

  /** A count of 9 sent with 10 shown as on hand, while something else adds 5. */
  private Response countedWhileReceiving(StockShop s, boolean commit) throws Exception {
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "10");
    }
    return BlockedRequest.whileHeld(
        source,
        c -> {
          hold(c, s.plain());
          TestSql.execute(
              c, "UPDATE stock_level SET on_hand = on_hand + 5 WHERE variant_id = ?", s.plain());
        },
        commit,
        () -> StockApi.count(s.plain(), "9", "10"));
  }

  // K2
  @Test
  @TestSecurity(
      user = "stock-count-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-waits")})
  void aCountThatWaitedForAChangeIsRefusedWithWhatIsOnHandNow() throws Exception {
    var s = shop("stock-count-waits");
    countedWhileReceiving(s, true)
        .then()
        .statusCode(409)
        .body("detail", is("Stock on hand is now 15"));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), StockShop.movements(c, s.plain()));
    }
  }

  // K2
  @Test
  @TestSecurity(
      user = "stock-count-undone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-undone")})
  void aCountThatWaitedForAChangeThatFailedIsSaved() throws Exception {
    countedWhileReceiving(shop("stock-count-undone"), false)
        .then()
        .statusCode(201)
        .body("movement.change", is(-1))
        .body("level.onHand", is(9));
  }

  // K1
  @Test
  @TestSecurity(
      user = "stock-deliver-twice",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-deliver-twice")})
  void anOrderDeliveredTwiceAtOnceLeavesOnce() throws Exception {
    var s = shop("stock-deliver-twice");
    long order;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "10");
      order = s.order(c, "confirmed", line(s.putoPack(), "4"));
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> TestSql.one(c, "SELECT id FROM sales_order WHERE id = ? FOR NO KEY UPDATE", order),
            true,
            List.of(
                () -> StockApi.onOrder(order, "deliver"),
                () -> StockApi.onOrder(order, "deliver")));
    assertEquals(
        List.of(200, 409), answers.stream().map(Response::statusCode).sorted().toList());
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("delivered -4 6"), StockShop.movements(c, s.plain()));
    }
  }

  // K3
  @Test
  @TestSecurity(
      user = "stock-deliver-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-deliver-waits")})
  void aDeliveryTakesFromWhatTheMovementBeforeItLeft() throws Exception {
    var s = shop("stock-deliver-waits");
    long order;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "10");
      order = s.order(c, "confirmed", line(s.putoPack(), "4"));
    }
    BlockedRequest.whileHeldByAll(
            source,
            c -> {
              hold(c, s.plain());
              TestSql.execute(
                  c, "UPDATE stock_level SET on_hand = 15 WHERE variant_id = ?", s.plain());
            },
            holder ->
                assertEquals(
                    List.of(),
                    TestSql.rows(
                        holder,
                        "SELECT id FROM sales_order WHERE id = ? FOR NO KEY UPDATE SKIP LOCKED",
                        order),
                    "the delivery waits without its order"),
            true,
            List.of(() -> StockApi.onOrder(order, "deliver")))
        .getFirst()
        .then()
        .statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("delivered -4 11"), StockShop.movements(c, s.plain()));
    }
  }

  // K6
  @Test
  @TestSecurity(
      user = "stock-deliver-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-deliver-order")})
  void aDeliveryHoldsTheLevelsByAscendingIdWhateverTheOrderOfItsLines() throws Exception {
    var s = shop("stock-deliver-order");
    long order;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.small(), "10");
      StockShop.track(c, s.large(), "10");
      order = s.order(c, "confirmed", line(s.largePack(), "1"), line(s.smallPack(), "2"));
    }
    BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, s.large()),
            holder ->
                assertEquals(
                    List.of(),
                    TestSql.rows(
                        holder,
                        "SELECT id FROM stock_level WHERE variant_id = ?"
                            + " FOR NO KEY UPDATE SKIP LOCKED",
                        s.small()),
                    "the delivery waits without the level of the lower id"),
            true,
            List.of(() -> StockApi.onOrder(order, "deliver")))
        .getFirst()
        .then()
        .statusCode(200);
  }

  /** Puto's tracking being switched, by whoever holds the levels a delivery needs. */
  private List<String> deliveredWhileSwitching(StockShop s, boolean tracked) throws Exception {
    long order;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "10");
      TestSql.execute(c, "UPDATE product SET stock_tracked = ? WHERE id = ?", !tracked, s.puto());
      order = s.order(c, "confirmed", line(s.putoPack(), "4"));
    }
    BlockedRequest.whileHeld(
            source,
            c -> {
              TestSql.one(c, "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE", s.puto());
              hold(c, s.plain());
              TestSql.execute(
                  c, "UPDATE product SET stock_tracked = ? WHERE id = ?", tracked, s.puto());
            },
            true,
            () -> StockApi.onOrder(order, "deliver"))
        .then()
        .statusCode(200);
    try (Connection c = source.getConnection()) {
      return StockShop.movements(c, s.plain());
    }
  }

  // Whether a product is tracked is read under its levels, with no lock on the product.
  @Test
  @TestSecurity(
      user = "stock-deliver-started",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-deliver-started")})
  void aDeliveryThatWaitedForAStartTakesFromItsCount() throws Exception {
    assertEquals(
        List.of("delivered -4 6"), deliveredWhileSwitching(shop("stock-deliver-started"), true));
  }

  @Test
  @TestSecurity(
      user = "stock-deliver-stopped",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-deliver-stopped")})
  void aDeliveryThatWaitedForAStopMovesNothing() throws Exception {
    assertEquals(List.of(), deliveredWhileSwitching(shop("stock-deliver-stopped"), false));
  }
}
