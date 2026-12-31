package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductionApi.made;
import static ph.com.ridgewell.county.api.RecipeShop.part;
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

/** A production run beside whatever else moves the same stock, on real locks (plan PI13, B19 to B24). */
@QuarkusTest
class ProductionConcurrencyTest {
  @Inject AgroalDataSource source;

  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var r = RecipeShop.make(c, subject);
      r.tocino(c);
      return r;
    }
  }

  /** Holds a variant's level for writing, as every action that moves it does. */
  private static void hold(Connection c, long variant) throws SQLException {
    TestSql.one(c, "SELECT id FROM stock_level WHERE variant_id = ? FOR NO KEY UPDATE", variant);
  }

  // B24
  @Test
  @TestSecurity(
      user = "production-twice",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-twice")})
  void oneRunSentTwiceAtOnceIsMadeOnce() throws Exception {
    var r = shop("production-twice");
    String body =
        made(r.shop().small(), "48", UUID.randomUUID(), part(r.pork().variant(), "10"));
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, r.shop().small()),
            true,
            List.of(() -> ProductionApi.record(body), () -> ProductionApi.record(body)));
    assertEquals(
        List.of(200, 201), answers.stream().map(Response::statusCode).sorted().toList());
    for (Response answer : answers)
      answer.then().body("id", is((int) answers.getFirst().path("id")));
    try (Connection c = source.getConnection()) {
      assertEquals(1, ProductionApi.runs(c, r.tenant()));
      assertEquals(List.of("produced 48 48"), StockShop.movements(c, r.shop().small()));
      assertEquals(List.of("used -10 -10"), StockShop.movements(c, r.pork().variant()));
    }
  }

  // B24. The key is read under the levels of its own run: used for another at that moment, it is
  // not seen, and its constraint refuses it.
  @Test
  @TestSecurity(
      user = "production-key-two-runs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-key-two-runs")})
  void oneKeySentForTwoVariantsAtOnceIsOfOneRun() throws Exception {
    var r = shop("production-key-two-runs");
    var s = r.shop();
    UUID key = UUID.randomUUID();
    BlockedRequest.whileHeld(
            source,
            c ->
                TestSql.execute(
                    c,
                    "INSERT INTO production_run(tenant_id,branch_id,variant_id,product_name,"
                        + "variant_label,unit_name,produced,actor_user_id,at,idempotency_key)"
                        + " SELECT id, "
                        + TestSql.firstBranch("business.id")
                        + ", ?,"
                        + " 'Puto', '', 'Pack', 5, owner_user_id, now(), ? FROM business WHERE id"
                        + " = ?",
                    s.plain(),
                    key,
                    s.tenant()),
            true,
            () -> ProductionApi.record(made(s.small(), "48", key, part(r.pork().variant(), "10"))))
        .then()
        .statusCode(409)
        .body("detail", is("A record with those details already exists"));
    try (Connection c = source.getConnection()) {
      assertEquals(1, ProductionApi.runs(c, r.tenant()));
      assertEquals(List.of(), StockShop.movements(c, r.pork().variant()));
    }
  }

  /** Whoever waits for a level of a lower id, or for a product, must not have this one yet. */
  private static void free(Connection holder, long variant) throws SQLException {
    assertEquals(
        1,
        TestSql.rows(
                holder,
                "SELECT id FROM stock_level WHERE variant_id = ? FOR NO KEY UPDATE SKIP LOCKED",
                variant)
            .size(),
        "waits with a level of a higher id");
  }

  // B19
  @Test
  @TestSecurity(
      user = "production-opposite",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-opposite")})
  void twoRunsThatNameTheirIngredientsInOppositeOrderAreBothMade() throws Exception {
    var r = shop("production-opposite");
    long pork = r.pork().variant();
    long sugar = r.sugar().variant();
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, pork),
            holder -> free(holder, sugar),
            true,
            List.of(
                () ->
                    ProductionApi.record(
                        made(r.shop().small(), "48", part(pork, "10"), part(sugar, "1"))),
                () ->
                    ProductionApi.record(
                        made(r.shop().plain(), "5", part(sugar, "2"), part(pork, "3")))));
    for (Response answer : answers) answer.then().statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("level 0"), StockShop.outOfStep(c, pork));
      assertEquals("-13 -3", onHand(c, pork) + " " + onHand(c, sugar));
    }
  }

  private static String onHand(Connection c, long variant) throws SQLException {
    return (String)
        TestSql.one(
                c,
                "SELECT trim_scale(on_hand)::text AS n FROM stock_level WHERE variant_id = ?",
                variant)
            .get("n");
  }

  // B20
  @Test
  @TestSecurity(
      user = "production-delivery",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-delivery")})
  void aRunAndADeliveryOfTheSameGoodsAreBothMadeWhateverTheOrderOfTheirLines() throws Exception {
    var r = shop("production-delivery");
    var s = r.shop();
    long order;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.large(), "0");
      order = s.order(c, "confirmed", line(s.largePack(), "1"), line(s.smallPack(), "2"));
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, s.small()),
            holder -> free(holder, s.large()),
            true,
            List.of(
                () ->
                    ProductionApi.record(
                        made(s.plain(), "5", part(s.large(), "4"), part(s.small(), "3"))),
                () -> StockApi.onOrder(order, "deliver")));
    answers.get(0).then().statusCode(201);
    answers.get(1).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals("-5 -5", onHand(c, s.small()) + " " + onHand(c, s.large()));
    }
  }

  // B21
  @Test
  @TestSecurity(
      user = "production-count",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-count")})
  void aRunTakesFromWhatACountLeftAndTheNextCountMustHaveSeenIt() throws Exception {
    var r = shop("production-count");
    long pork = r.pork().variant();
    BlockedRequest.whileHeld(
            source,
            c -> {
              hold(c, pork);
              TestSql.execute(c, "UPDATE stock_level SET on_hand = 30 WHERE variant_id = ?", pork);
            },
            true,
            () -> ProductionApi.record(made(r.shop().small(), "48", part(pork, "10"))))
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("used -10 20"), StockShop.movements(c, pork));
    }
    StockApi.count(pork, "29", "30").then().statusCode(409);
    StockApi.count(pork, "19", "20").then().statusCode(201);
  }

  /** Holds a product as whoever switches its tracking, saves its recipe or its unit does. */
  private static void holdProduct(Connection c, long product) throws SQLException {
    TestSql.one(c, "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE", product);
  }

  /** Whoever waits for a product of a lower id must not have this one yet, not even for reading. */
  private static void freeProduct(Connection holder, long product) throws SQLException {
    assertEquals(
        1,
        TestSql.rows(
                holder, "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE SKIP LOCKED", product)
            .size(),
        "waits with a product of a higher id");
  }

  /** The order of ADR 0013, and threat T15: a save of a recipe locks the same products so. */
  @Test
  @TestSecurity(
      user = "production-lock-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-lock-order")})
  void aRunLocksProductsByAscendingIdWhetherWhatItMakesComesFirstOrLast() throws Exception {
    var r = shop("production-lock-order");
    long small = r.shop().small();
    long pork = r.pork().variant();
    for (String run :
        List.of(made(small, "48", part(pork, "10")), made(pork, "5", part(small, "2"))))
      BlockedRequest.whileHeldByAll(
              source,
              c -> holdProduct(c, r.shop().tocino()),
              holder -> freeProduct(holder, r.pork().product()),
              true,
              List.of(() -> ProductionApi.record(run)))
          .getFirst()
          .then()
          .statusCode(201);
  }

  // B22
  @Test
  @TestSecurity(
      user = "production-stop",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-stop")})
  void aRunThatWaitedForAnIngredientsStopMovesNothingOfIt() throws Exception {
    var r = shop("production-stop");
    long pork = r.pork().variant();
    long small = r.shop().small();
    BlockedRequest.whileHeldByAll(
            source,
            c -> {
              holdProduct(c, r.pork().product());
              TestSql.execute(
                  c,
                  "UPDATE product SET stock_tracked = false WHERE id = ?",
                  r.pork().product());
            },
            holder -> free(holder, small),
            true,
            List.of(() -> ProductionApi.record(made(small, "48", part(pork, "10")))))
        .getFirst()
        .then()
        .statusCode(201)
        .body("lines[0].used", is(10));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), StockShop.movements(c, pork));
      assertEquals(List.of("produced 48 48"), StockShop.movements(c, small));
    }
  }

  // B23
  @Test
  @TestSecurity(
      user = "production-recipe",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-recipe")})
  void aRunThatWaitedForASaveOfItsRecipeKeepsTheNewPlan() throws Exception {
    var r = shop("production-recipe");
    long small = r.shop().small();
    BlockedRequest.whileHeld(
            source,
            c -> {
              holdProduct(c, r.shop().tocino());
              TestSql.execute(c, "UPDATE recipe SET yield = 24 WHERE variant_id = ?", small);
              TestSql.execute(
                  c,
                  "UPDATE recipe_line SET quantity = 7 WHERE ingredient_variant_id = ?",
                  r.pork().variant());
            },
            true,
            () -> ProductionApi.record(made(small, "48", part(r.pork().variant(), "13"))))
        .then()
        .statusCode(201)
        .body("yield", is(24))
        .body("lines[0].planned", is(14))
        .body("lines[0].used", is(13));
  }
}
