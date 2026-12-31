package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.RecipeShop.part;
import static ph.com.ridgewell.county.api.StockShop.line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the business reads of its stock (plan PI11, S0 to S3 and C3). */
@QuarkusTest
class StockListApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  // S0
  @Test
  @TestSecurity(
      user = "stock-read-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-read-new")})
  void aProductNobodyTracksHasNothingOnHandInAnyVariant() throws SQLException {
    var s = shop("stock-read-new");
    StockApi.ofProduct(s.tocino())
        .then()
        .statusCode(200)
        .body("productId", is((int) s.tocino()))
        .body("productName", is("Tocino"))
        .body("tracked", is(false))
        .body("unitName", is("Pack"))
        .body("fractional", is(false))
        .body("variants.id", contains((int) s.small(), (int) s.large()))
        .body("variants.productId", everyItem(is((int) s.tocino())))
        .body("variants.productName", everyItem(is("Tocino")))
        .body("variants.variantLabel", contains("250 g", "500 g"))
        .body("variants.unitName", everyItem(is("Pack")))
        .body("variants.active", everyItem(is(true)))
        .body("variants.onHand", everyItem(is(0)))
        .body("variants.committed", everyItem(is(0)))
        .body("variants.available", everyItem(is(0)));
    StockApi.ofProduct(s.longganisa())
        .then()
        .statusCode(200)
        .body("unitName", is("Kilo"))
        .body("fractional", is(true));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.stockTracked", contains(false, false, false));
  }

  // S0
  @Test
  @TestSecurity(
      user = "stock-read-promised",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-read-promised")})
  void whatItsPlacedAndConfirmedOrdersHoldIsPromisedInItsBaseUnit() throws SQLException {
    var s = shop("stock-read-promised");
    try (Connection c = source.getConnection()) {
      s.order(c, "placed", line(s.smallCase(), "1"), line(s.smallPack(), "3"));
      s.order(c, "confirmed", line(s.smallPack(), "2"), line(s.kilo(), "1.25"));
      s.order(c, "delivered", line(s.smallPack(), "100"), line(s.largePack(), "100"));
      s.order(c, "cancelled", line(s.smallCase(), "100"), line(s.kilo(), "100"));
      TestSql.execute(c, "UPDATE stock_level SET on_hand = 40 WHERE variant_id = ?", s.small());
    }
    assertEquals(
        List.of("250 g 40 29 11", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
    assertEquals(
        List.of(" 0 1.25 -1.25"), StockApi.figures(StockApi.ofProduct(s.longganisa())));
  }

  // S0
  @Test
  @TestSecurity(
      user = "stock-read-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-read-retired")})
  void aRetiredVariantIsListedAsNotInUseAndSoIsEveryVariantOfAnInactiveProduct()
      throws SQLException {
    var s = shop("stock-read-retired");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.large());
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", s.puto());
    }
    StockApi.ofProduct(s.tocino()).then().statusCode(200).body("variants.active", contains(true, false));
    StockApi.ofProduct(s.puto()).then().statusCode(200).body("variants.active", contains(false));
  }

  private void track(long... products) throws SQLException {
    try (Connection c = source.getConnection()) {
      for (long product : products)
        TestSql.execute(c, "UPDATE product SET stock_tracked = true WHERE id = ?", product);
    }
  }

  // S1
  @Test
  @TestSecurity(
      user = "stock-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-list")})
  void theListHasTheVariantsOfTrackedProductsByProductThenVariant() throws SQLException {
    var s = shop("stock-list");
    StockApi.list("").then().statusCode(200).body("items", empty()).body("nextCursor", nullValue());
    track(s.longganisa(), s.tocino());
    try (Connection c = source.getConnection()) {
      s.order(c, "placed", line(s.smallCase(), "1"), line(s.kilo(), "0.5"));
      TestSql.execute(c, "UPDATE stock_level SET on_hand = 30 WHERE variant_id = ?", s.small());
    }
    var list = StockApi.list("");
    list.then()
        .statusCode(200)
        .body("nextCursor", nullValue())
        .body("items.id", contains((int) s.small(), (int) s.large(), (int) s.loose()))
        .body("items.productId", contains((int) s.tocino(), (int) s.tocino(), (int) s.longganisa()))
        .body("items.productName", contains("Tocino", "Tocino", "Longganisa"))
        .body("items.unitName", contains("Pack", "Pack", "Kilo"));
    assertEquals(List.of("250 g 30 24 6", "500 g 0 0 0", " 0 0.5 -0.5"), StockApi.page(list));
  }

  // S1
  @Test
  @TestSecurity(
      user = "stock-list-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-list-pages")})
  void twoVariantsOfOneProductOnTwoPagesComeOnceEach() throws SQLException {
    var s = shop("stock-list-pages");
    track(s.longganisa(), s.tocino());
    List<Integer> read = new ArrayList<>();
    String after = "";
    for (int page = 0; page < 3; page++) {
      var json =
          StockApi.list("?limit=1" + after).then().statusCode(200).extract().jsonPath();
      read.addAll(json.getList("items.id", Integer.class));
      after = "&after=" + json.getString("nextCursor");
      assertEquals(page < 2, json.getString("nextCursor") != null);
      if (page == 0)
        assertEquals(
            "[\"s\"," + s.tocino() + "," + s.small() + "," + first(s) + "]",
            new String(Base64.getUrlDecoder().decode(json.getString("nextCursor")), UTF_8));
    }
    assertEquals(List.of((int) s.small(), (int) s.large(), (int) s.loose()), read);
  }

  // C3
  @Test
  @TestSecurity(
      user = "stock-holding",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-holding")})
  void theOpenOrdersOfAVariantComeByDeliveryDateThenNumber() throws SQLException {
    var s = shop("stock-holding");
    long inTwoDays;
    long bens;
    long rosas;
    try (Connection c = source.getConnection()) {
      inTwoDays =
          s.order(c, s.rosa(), 2, "placed", line(s.smallCase(), "1"), line(s.smallPack(), "3"));
      s.order(c, "delivered", line(s.smallPack(), "4"));
      bens = s.order(c, s.ben(), 1, "confirmed", line(s.smallPack(), "2"));
      s.order(c, "cancelled", line(s.smallPack(), "5"));
      rosas = s.order(c, "placed", line(s.largePack(), "9"), line(s.smallPack(), "1"));
      s.order(c, "placed", line(s.largePack(), "9"), line(s.putoPack(), "9"));
    }
    StockApi.openOrders(s.small())
        .then()
        .statusCode(200)
        .body("count", is(3))
        .body("items.orderId", contains((int) bens, (int) rosas, (int) inTwoDays))
        .body("items.number", contains(3, 5, 1))
        .body("items.resellerName", contains("Ben", "Rosa", "Rosa"))
        .body("items.status", contains("confirmed", "placed", "placed"))
        .body("items.baseQuantity", contains(2, 1, 27))
        .body(
            "items[0].keySet()",
            containsInAnyOrder(
                "orderId",
                "number",
                "branchId",
                "resellerName",
                "deliveryDate",
                "status",
                "baseQuantity"));
    StockApi.openOrders(s.loose())
        .then()
        .statusCode(200)
        .body("count", is(0))
        .body("items", empty());
  }

  // C3
  @Test
  @TestSecurity(
      user = "stock-holding-many",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-holding-many")})
  void theFirstFiftyOpenOrdersAreListedAndEveryOneIsCounted() throws SQLException {
    var s = shop("stock-holding-many");
    try (Connection c = source.getConnection()) {
      for (int i = 0; i < 51; i++) s.order(c, "placed", line(s.putoPack(), "1"));
    }
    StockApi.openOrders(s.plain())
        .then()
        .statusCode(200)
        .body("count", is(51))
        .body("items", hasSize(50))
        .body("items[49].number", is(50));
  }

  /** A tracked variant with so much on hand and this reorder point. */
  private static void level(Connection c, long variant, String onHand, String reorderPoint)
      throws SQLException {
    StockShop.track(c, variant, onHand);
    TestSql.execute(
        c,
        "UPDATE stock_level SET reorder_point = ?::numeric WHERE variant_id = ?",
        reorderPoint,
        variant);
  }

  // S2
  @Test
  @TestSecurity(
      user = "stock-low",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-low")})
  void aVariantOnSaleIsLowFromItsReorderPointDownAndLowTrueListsOnlyThose() throws SQLException {
    var s = shop("stock-low");
    long retired;
    try (Connection c = source.getConnection()) {
      s.order(c, "placed", line(s.smallCase(), "1"));
      s.order(c, "delivered", line(s.largePack(), "3"));
      level(c, s.small(), "30", "6");
      level(c, s.large(), "7", "6");
      retired = CatalogFixtures.variant(c, s.tocino(), "1 kg", "400");
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", retired);
      level(c, retired, "0", "6");
      StockShop.track(c, s.loose(), "0");
      level(c, s.plain(), "0", "6");
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", s.puto());
    }
    StockApi.list("")
        .then()
        .statusCode(200)
        .body(
            "items.id",
            contains(
                (int) s.small(),
                (int) s.large(),
                (int) retired,
                (int) s.loose(),
                (int) s.plain()))
        .body("items.low", contains(true, false, false, false, false));
    StockApi.list("?low=true").then().statusCode(200).body("items.id", contains((int) s.small()));

    StockApi.adjust(s.small(), "received", "1").then().statusCode(201).body("level.low", is(false));
    StockApi.adjust(s.large(), "lost", "1").then().statusCode(201).body("level.low", is(true));
    StockApi.list("?low=true").then().statusCode(200).body("items.id", contains((int) s.large()));

    StockApi.stop(s.tocino()).then().statusCode(200).body("variants.low", everyItem(is(false)));
    StockApi.list("?low=true").then().statusCode(200).body("items", empty());
  }

  // S2
  @Test
  @TestSecurity(
      user = "stock-low-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-low-pages")})
  void theLowVariantsArePagedByThemselves() throws SQLException {
    var s = shop("stock-low-pages");
    try (Connection c = source.getConnection()) {
      level(c, s.small(), "9", "6");
      level(c, s.large(), "1", "6");
      level(c, s.loose(), "0.5", "0.5");
    }
    var first = StockApi.list("?low=true&limit=1");
    first.then().statusCode(200).body("items.id", contains((int) s.large()));
    StockApi.list("?low=true&limit=1&after=" + first.path("nextCursor"))
        .then()
        .statusCode(200)
        .body("items.id", contains((int) s.loose()))
        .body("nextCursor", nullValue());
  }

  // S1
  @Test
  @TestSecurity(
      user = "stock-low-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-low-refused")})
  void anyOtherLowIsRefusedOnItsName() throws SQLException {
    shop("stock-low-refused");
    for (String low : List.of("low=false", "low=TRUE", "low=1", "low=", "low"))
      StockApi.list("?" + low)
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("low"))
          .body("errors.low", is("Use true, or leave it out"));
  }

  // S3
  @Test
  @TestSecurity(
      user = "stock-history",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-history")})
  void theMovementsOfAVariantComeNewestFirstWithWhoMadeThem() throws SQLException {
    var s = shop("stock-history");
    long order;
    try (Connection c = source.getConnection()) {
      long staff = TestOwners.addStaff(c, s.tenant(), "stock-history-staff");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Ana' WHERE id = ?", staff);
      TestSql.execute(
          c, "UPDATE app_user SET display_name = 'Jo' WHERE id = ?", AuditRows.owner(c, s.tenant()));
      s.order(c, "cancelled", line(s.putoPack(), "1"));
      order = s.order(c, "confirmed", line(s.smallCase(), "1"));
      StockShop.track(c, s.small(), "0");
      StockShop.track(c, s.large(), "0");
      TestSql.execute(
          c,
          "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,change,on_hand_after,reason,"
              + "note,"
              + "actor_user_id,at) VALUES (?,"
              + TestSql.firstBranch(s.tenant())
              + ",?,30,30,'returned','From Ben',?,now())",
          s.tenant(),
          s.small(),
          staff);
      TestSql.execute(c, "UPDATE stock_level SET on_hand = 30 WHERE variant_id = ?", s.small());
    }
    StockApi.adjust(s.large(), "received", "7").then().statusCode(201);
    StockApi.onOrder(order, "deliver").then().statusCode(200);
    StockApi.count(s.small(), "5", "6").then().statusCode(201);

    StockApi.movements(s.small(), "")
        .then()
        .statusCode(200)
        .body("nextCursor", nullValue())
        .body("items.reason", contains("count", "delivered", "returned"))
        .body("items.change", contains(-1, -24, 30))
        .body("items.onHandAfter", contains(5, 6, 30))
        .body("items.note", contains("", "", "From Ben"))
        .body("items.actorName", contains("Jo", "Jo", "Ana"))
        .body("items.actorRole", contains("owner", "owner", "staff"))
        .body("items.orderId", contains(nullValue(), is((int) order), nullValue()))
        .body("items.orderNumber", contains(nullValue(), is(2), nullValue()));
    StockApi.movements(s.loose(), "").then().statusCode(200).body("items", empty());
  }

  // S3
  @Test
  @TestSecurity(
      user = "stock-history-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-history-pages")})
  void theMovementsComeInPages() throws SQLException {
    var s = shop("stock-history-pages");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "0");
    }
    for (String quantity : List.of("1", "2", "3"))
      StockApi.adjust(s.plain(), "received", quantity).then().statusCode(201);
    var first = StockApi.movements(s.plain(), "?limit=2");
    first.then().statusCode(200).body("items.change", contains(3, 2));
    String after = first.path("nextCursor");
    assertEquals(
        "[\"m\"," + first.path("items[1].id") + "]",
        new String(Base64.getUrlDecoder().decode(after), UTF_8));
    StockApi.movements(s.plain(), "?limit=2&after=" + after)
        .then()
        .statusCode(200)
        .body("items.change", contains(1))
        .body("nextCursor", nullValue());
  }

  /**
   * Writes a movement of 1 for a reason no release knows, as a later one would: the check on the
   * reason is dropped for it and put back as it was, for every row from then on.
   */
  private static void movedForALaterReason(Connection c, StockShop s, long variant)
      throws SQLException {
    c.setAutoCommit(false);
    String check =
        (String)
            TestSql.one(
                    c,
                    "SELECT pg_get_constraintdef(oid) AS d FROM pg_constraint WHERE conname ="
                        + " 'stock_movement_reason_check' AND conrelid = 'stock_movement'::regclass")
                .get("d");
    TestSql.execute(c, "ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_reason_check");
    TestSql.execute(
        c,
        "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,change,on_hand_after,reason,"
            + "actor_user_id,at) SELECT id, "
            + TestSql.firstBranch("business.id")
            + ", ?, 1, 1, 'zz_later', owner_user_id, now() FROM business WHERE id = ?",
        variant,
        s.tenant());
    TestSql.execute(
        c,
        "ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_reason_check "
            + check
            + (check.endsWith("NOT VALID") ? "" : " NOT VALID"));
    c.commit();
    c.setAutoCommit(true);
  }

  // Plan PI12, S1
  @Test
  @TestSecurity(
      user = "stock-list-lots",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-list-lots")})
  void whatIsInNoLotIsOnHandLessTheLotsOfThatVariant() throws SQLException {
    var s = shop("stock-list-lots");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.small(), "4");
      StockShop.track(c, s.large(), "-3");
    }
    StockApi.list("")
        .then()
        .statusCode(200)
        .body("items.lotsTracked", contains(false, false))
        .body("items.onHand", contains(4, -3))
        .body("items.withoutLot", contains(4, -3));
    StockApi.ofProduct(s.tocino())
        .then()
        .statusCode(200)
        .body("lotsTracked", is(false))
        .body("variants.lotsTracked", contains(false, false))
        .body("variants.withoutLot", contains(4, -3));

    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      StockShop.lot(c, s.small(), "A1", "2027-02-20", "10");
      StockShop.lot(c, s.small(), "", "2027-02-15", "5");
      StockShop.lot(c, s.large(), "A1", null, "2");
    }
    StockApi.ofProduct(s.tocino())
        .then()
        .statusCode(200)
        .body("lotsTracked", is(true))
        .body("variants.lotsTracked", contains(true, true))
        .body("variants.onHand", contains(19, -1))
        .body("variants.withoutLot", contains(4, -3));
    StockApi.list("").then().statusCode(200).body("items.withoutLot", contains(4, -3));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.lotsTracked", contains(true, false, false));
  }

  // Plan PI12, AV1
  @Test
  @TestSecurity(
      user = "stock-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-expired")})
  void whatIsExpiredIsNotAvailableFromTheDayAfterItsLastInManila() throws SQLException {
    var s = shop("stock-expired");
    try (Connection c = source.getConnection()) {
      StockShop.fourOfTwentyGoodToTheThirteenth(c, s);
      StockShop.track(c, s.plain(), "3");
    }
    clock.pin(manila("2027-02-13T23:59:00"));
    StockApi.list("")
        .then()
        .statusCode(200)
        .body("items.expired", contains(0, 0, 0))
        .body("items.available", contains(14, 5, 3));

    clock.pin(manila("2027-02-14T00:00:00"));
    StockApi.list("")
        .then()
        .statusCode(200)
        .body("items.onHand", contains(20, 5, 3))
        .body("items.withoutLot", contains(11, 5, 3))
        .body("items.expired", contains(4, 0, 0))
        .body("items.committed", contains(6, 0, 0))
        .body("items.available", contains(10, 5, 3));
    StockApi.ofProduct(s.tocino())
        .then()
        .statusCode(200)
        .body("variants.expired", contains(4, 0))
        .body("variants.available", contains(10, 5));
    LotApi.receive(s.small(), "received", "2", "B7", "2027-02-13")
        .then()
        .statusCode(201)
        .body("level.onHand", is(22))
        .body("level.expired", is(6))
        .body("level.available", is(10));
  }

  // Plan PI12, H1
  @Test
  @TestSecurity(
      user = "stock-history-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-history-lot")})
  void aMovementOfALotSaysWhichAndAnyOtherSaysNone() throws SQLException {
    var s = shop("stock-history-lot");
    long both;
    long dated;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "0");
      StockApi.adjust(s.plain(), "received", "2")
          .then()
          .statusCode(201)
          .body("movement", hasEntry("lotId", null));
      both = StockShop.lot(c, s.plain(), "A1", "2027-02-20", "10");
      dated = StockShop.lot(c, s.plain(), "", "2027-02-15", "5");
    }
    StockApi.movements(s.plain(), "")
        .then()
        .statusCode(200)
        .body("items.change", contains(5, 10, 2))
        .body("items.onHandAfter", contains(17, 12, 2))
        .body("items.lotId", contains(is((int) dated), is((int) both), nullValue()))
        .body("items.lotCode", contains(is(""), is("A1"), nullValue()))
        .body("items.lotExpiresOn", contains(is("2027-02-15"), is("2027-02-20"), nullValue()));
  }

  // Plan PI13, B16
  @Test
  @TestSecurity(
      user = "stock-history-run",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-history-run")})
  void aMovementOfARunSaysWhichAndAnyOtherSaysNone() throws SQLException {
    var s = shop("stock-history-run");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "0");
      StockShop.track(c, s.loose(), "0");
    }
    StockApi.adjust(s.plain(), "received", "2")
        .then()
        .statusCode(201)
        .body("movement", hasEntry("productionRunId", null));
    int run =
        ProductionApi.record(ProductionApi.made(s.plain(), "40", part(s.loose(), "2.5")))
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    StockApi.movements(s.plain(), "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("produced", "received"))
        .body("items.change", contains(40, 2))
        .body("items.productionRunId", contains(is(run), nullValue()));
    StockApi.movements(s.loose(), "")
        .then()
        .body("items.reason", contains("used"))
        .body("items.change", contains(-2.5f))
        .body("items.productionRunId", contains(run));
  }

  // Plan PI12, F1: a release rolled back to reads what the one after it wrote (ADR 0009).
  @Test
  @TestSecurity(
      user = "stock-history-later",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-history-later")})
  void aMovementForAReasonThisReleaseDoesNotKnowIsLeftOut() throws SQLException {
    var s = shop("stock-history-later");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "0");
      StockApi.adjust(s.plain(), "received", "2").then().statusCode(201);
      movedForALaterReason(c, s, s.plain());
    }
    StockApi.adjust(s.plain(), "received", "3").then().statusCode(201);

    StockApi.movements(s.plain(), "")
        .then()
        .statusCode(200)
        .body("items.change", contains(3, 2))
        .body("nextCursor", nullValue());
    var first = StockApi.movements(s.plain(), "?limit=1");
    first.then().statusCode(200).body("items.change", contains(3));
    StockApi.movements(s.plain(), "?limit=1&after=" + first.path("nextCursor"))
        .then()
        .statusCode(200)
        .body("items.change", contains(2))
        .body("nextCursor", nullValue());
  }

  // S3
  @Test
  @TestSecurity(
      user = "stock-history-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-history-refused")})
  void aBadLimitOrACursorOfAnotherListIsRefusedOnItsName() throws SQLException {
    var s = shop("stock-history-refused");
    for (String limit : List.of("0", "201", "x", ""))
      StockApi.movements(s.plain(), "?limit=" + limit)
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("limit"));
    for (String cursor : List.of("[\"s\",1,2]", "[\"a\",1]", "[\"m\",0]", "[\"m\",1,2]", "[\"m\"]", "m"))
      StockApi.movements(
              s.plain(),
              "?after=" + Base64.getUrlEncoder().withoutPadding().encodeToString(cursor.getBytes(UTF_8)))
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("after"));
  }

  // Plan PI14, H1
  @Test
  @TestSecurity(
      user = "stock-from-supplier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-from-supplier")})
  void aMovementOfAReceiptSaysWhoseAndOfWhichPurchaseOrderAndAnyOtherSaysNone() throws SQLException {
    PurchaseShop s;
    long order;
    long line;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "stock-from-supplier");
      StockShop.track(c, s.flour().variant(), "0");
      PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), "cancelled");
      order =
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), "ordered");
      line = PurchaseFixtures.lineOf(c, order);
      // It is called what it was when it was ordered.
      TestSql.execute(c, "UPDATE supplier SET name = 'Bayan' WHERE id = ?", s.supplier());
    }
    long flour = s.flour().variant();
    StockApi.adjust(flour, "received", "2")
        .then()
        .statusCode(201)
        .body("movement", hasEntry("purchaseOrderId", null))
        .body("movement", hasEntry("purchaseOrderNumber", null))
        .body("movement", hasEntry("supplierName", null));
    PurchaseApi.receive(order, PurchaseApi.receipt(PurchaseApi.came(line, "4", "0")))
        .then()
        .statusCode(201);
    StockApi.movements(flour, "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("received", "received"))
        .body("items.purchaseOrderId", contains(is((int) order), nullValue()))
        .body("items.purchaseOrderNumber", contains(is(2), nullValue()))
        .body("items.supplierName", contains(is("Acme"), nullValue()))
        .body("items.orderId", contains(nullValue(), nullValue()));
    StockApi.movements(flour, "?limit=1").then().body("items.supplierName", contains("Acme"));
  }

  private long first(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return BranchFixtures.first(c, s.tenant());
    }
  }

  // Plan PI15, A-K1
  @Test
  @TestSecurity(
      user = "stock-read-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-read-branch")})
  void stockItsMovementsAndTheOrdersThatHoldItSayTheirBranch() throws SQLException {
    var s = shop("stock-read-branch");
    int main = (int) first(s);
    int cebu;
    track(s.tocino());
    try (Connection c = source.getConnection()) {
      s.order(c, "placed", line(s.smallPack(), "1"));
      cebu = (int) BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.ben(), cebu);
      s.order(c, s.ben(), 2, "placed", line(s.smallPack(), "2"));
      StockApi.openOrders(s.small())
          .then()
          .statusCode(200)
          .body("count", is(2))
          .body("items.branchId", contains(main, cebu));
    }
    StockApi.list("").then().statusCode(200).body("items.branchId", contains(main, cebu, main, cebu));
    StockApi.ofProduct(s.tocino())
        .then()
        .statusCode(200)
        .body("variants.branchId", contains(main, cebu, main, cebu));
    StockApi.adjust(s.small(), "received", "7").then().statusCode(201);
    StockApi.movements(s.small(), "")
        .then()
        .statusCode(200)
        .body("items.branchId", contains(main));
  }
}
