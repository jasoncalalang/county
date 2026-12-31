package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Turning the stock of a product on and off (plan PI11, U1 to U4). */
@QuarkusTest
class StockTrackingApiTest {
  private static final Instant AT = manila("2026-12-24T10:15:00");
  private static final String EVERY = "Count every variant of this product";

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

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  // U1
  @Test
  @TestSecurity(
      user = "stock-start",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start")})
  void trackingStartsWithACountOfEachVariantWhateverIsPromised() throws SQLException {
    var s = shop("stock-start");
    try (Connection c = source.getConnection()) {
      s.order(c, "placed", line(s.smallCase(), "1"), line(s.largePack(), "9"));
    }
    clock.pin(AT);

    var started =
        StockApi.start(s.tocino(), opening(s.large(), "4", "9"), opening(s.small(), "40", "24"));

    started.then().statusCode(200).body("tracked", is(true));
    assertEquals(List.of("250 g 40 24 16", "500 g 4 9 -5"), StockApi.figures(started));
    assertEquals(
        List.of("250 g 40 24 16", "500 g 4 9 -5"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.name", contains("Tocino", "Longganisa", "Puto"))
        .body("items.stockTracked", contains(true, false, false));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("opening 40 40"), StockShop.movements(c, s.small()));
      assertEquals(List.of("opening 4 4"), StockShop.movements(c, s.large()));
      for (var movement :
          TestSql.rows(c, "SELECT * FROM stock_movement WHERE tenant_id = ?", s.tenant())) {
        assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(movement, "actor_user_id"));
        assertEquals(AT, AuditRows.instant(movement.get("at")));
        assertEquals("", movement.get("note"));
      }
    }
  }

  // U1
  @Test
  @TestSecurity(
      user = "stock-start-loose",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-loose")})
  void aCountOfNothingAndOneWithDecimalsAreCounts() throws SQLException {
    var s = shop("stock-start-loose");
    StockApi.start(s.longganisa(), opening(s.loose(), "2.501", "0")).then().statusCode(200);
    StockApi.start(s.puto(), opening(s.plain(), "0", "0")).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("opening 2.501 2.501"), StockShop.movements(c, s.loose()));
      assertEquals(List.of("opening 0 0"), StockShop.movements(c, s.plain()));
    }
  }

  // U1, T16
  @Test
  @TestSecurity(
      user = "stock-start-zero",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-zero")})
  void aZeroTypedWithAHugeExponentStartsFromNothing() throws SQLException {
    var s = shop("stock-start-zero");
    StockApi.start(s.puto(), opening(s.plain(), "0e-100000", "0")).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("opening 0 0"), StockShop.movements(c, s.plain()));
    }
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains(field))
        .body("errors.'" + field + "'", message == null ? notNullValue() : is(message));
  }

  // U3
  @Test
  @TestSecurity(
      user = "stock-start-variants",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-variants")})
  void everyVariantOfTheProductIsCountedOnce() throws SQLException {
    var s = shop("stock-start-variants");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.large());
    }
    var before = stored(s);
    String small = opening(s.small(), "5", "0");
    String large = opening(s.large(), "5", "0");
    String path = "/api/products/" + s.tocino() + "/stock-tracking/start";
    for (String body : List.of("{}", "{\"counts\":null}"))
      refused(
          given().basePath("").contentType("application/json").body(body).post(path),
          "counts",
          EVERY);
    refused(StockApi.start(s.tocino()), "counts", EVERY);
    refused(
        StockApi.start(s.tocino(), Collections.nCopies(21, small).toArray(String[]::new)),
        "counts",
        EVERY);
    // The retired one is left out, one is there twice, and one twice beside the other.
    refused(StockApi.start(s.tocino(), small), "counts", EVERY);
    refused(StockApi.start(s.tocino(), small, small), "counts", EVERY);
    refused(StockApi.start(s.tocino(), small, large, small), "counts", EVERY);
    for (long other : new long[] {s.plain(), Long.MAX_VALUE})
      refused(
          StockApi.start(s.tocino(), small, opening(other, "5", "0")),
          "counts[1].variantId",
          "This is not a variant of this product");
    refused(
        StockApi.start(s.tocino(), "{\"counted\":5,\"expectedCommitted\":0}", large),
        "counts[0].variantId",
        null);
    assertEquals(before, stored(s));
    StockApi.start(s.tocino(), small, large).then().statusCode(200);
  }

  // U3
  @Test
  @TestSecurity(
      user = "stock-start-figures",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-figures")})
  void aCountAndThePromisedFigureAreRefusedOutOfTheirBounds() throws SQLException {
    var s = shop("stock-start-figures");
    var before = stored(s);
    String large = opening(s.large(), "5", "0");
    String[][] counts = {
      {"null", null},
      {"-1", "Use 0 or more"},
      {"1.5", "Use a whole number"},
      {"1.0001", "Use up to 3 decimal places"},
      {"10000000", "Use at most 9999999.999"},
      {"1e400", "Use at most 9999999.999"}
    };
    for (String[] row : counts)
      refused(
          StockApi.start(s.tocino(), large, opening(s.small(), row[0], "0")),
          "counts[1].counted",
          row[1]);
    refused(
        StockApi.start(s.longganisa(), opening(s.loose(), "1.0001", "0")),
        "counts[0].counted",
        "Use up to 3 decimal places");
    for (String promised : List.of("null", "-1", "0.0001", "100000000000", "1e400"))
      refused(
          StockApi.start(s.tocino(), large, opening(s.small(), "5", promised)),
          "counts[1].expectedCommitted",
          null);
    // Two at once are both named.
    StockApi.start(s.tocino(), opening(s.large(), "-1", "0"), opening(s.small(), "1.5", "0"))
        .then()
        .statusCode(422)
        .body("errors.keySet()", containsInAnyOrder("counts[0].counted", "counts[1].counted"));
    assertEquals(before, stored(s));
    StockApi.start(s.tocino(), large, opening(s.small(), "9999999", "0"))
        .then()
        .statusCode(200);
  }

  // U2
  @Test
  @TestSecurity(
      user = "stock-start-twice",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-twice")})
  void aTrackedProductIsNotStartedAgain() throws SQLException {
    var s = shop("stock-start-twice");
    StockApi.start(s.puto(), opening(s.plain(), "5", "0")).then().statusCode(200);
    var before = stored(s);
    StockApi.start(s.puto(), opening(s.plain(), "7", "0"))
        .then()
        .statusCode(409)
        .body("detail", is("Stock is already tracked"));
    assertEquals(before, stored(s));
  }

  // U2
  @Test
  @TestSecurity(
      user = "stock-stop",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-stop")})
  void stoppingKeepsTheLevelsAndTheHistoryAndTheNextStartCountsAgain() throws SQLException {
    var s = shop("stock-stop");
    StockApi.start(s.puto(), opening(s.plain(), "12", "0")).then().statusCode(200);

    var stopped = StockApi.stop(s.puto());

    stopped.then().statusCode(200).body("tracked", is(false));
    assertEquals(List.of(" 12 0 12"), StockApi.figures(stopped));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("opening 12 12"), StockShop.movements(c, s.plain()));
    }
    var before = stored(s);
    StockApi.stop(s.puto())
        .then()
        .statusCode(409)
        .body("detail", is("Stock is not tracked for this product"));
    assertEquals(before, stored(s));

    var again = StockApi.start(s.puto(), opening(s.plain(), "9", "0"));
    again.then().statusCode(200).body("tracked", is(true));
    assertEquals(List.of(" 9 0 9"), StockApi.figures(again));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("opening 12 12", "opening -3 9"), StockShop.movements(c, s.plain()));
    }
  }

  // Plan PI12, L4: with the stock not counted its lots would stay on, and count for nothing.
  @Test
  @TestSecurity(
      user = "stock-stop-lots",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-stop-lots")})
  void stockIsTrackedForAsLongAsItsLotsAre() throws SQLException {
    var s = shop("stock-stop-lots");
    StockApi.start(s.puto(), opening(s.plain(), "12", "0")).then().statusCode(200);
    LotApi.start(s.puto()).then().statusCode(200);
    var before = stored(s);
    StockApi.stop(s.puto())
        .then()
        .statusCode(409)
        .body("detail", is("Stop lot tracking first"));
    assertEquals(before, stored(s));
    StockApi.ofProduct(s.puto()).then().statusCode(200).body("tracked", is(true));

    LotApi.stop(s.puto()).then().statusCode(200);
    StockApi.stop(s.puto()).then().statusCode(200).body("tracked", is(false));
  }

  private static final String CHANGED = "Orders changed while you were counting";

  private static Response order(long order, String action, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/orders/" + order + "/" + action);
  }

  // U4
  @Test
  @TestSecurity(
      user = "stock-start-delivered",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-delivered")})
  void anOrderDeliveredWhileTheGoodsWereCountedRefusesTheCount() throws SQLException {
    var s = shop("stock-start-delivered");
    long order;
    try (Connection c = source.getConnection()) {
      order = s.order(c, "confirmed", line(s.smallPack(), "20"));
    }
    order(order, "deliver", "{\"paid\":true}").then().statusCode(200);
    var before = stored(s);
    String large = opening(s.large(), "5", "0");
    StockApi.start(s.tocino(), large, opening(s.small(), "50", "20"))
        .then()
        .statusCode(409)
        .body("detail", is(CHANGED));
    assertEquals(before, stored(s));
    StockApi.start(s.tocino(), large, opening(s.small(), "30", "0")).then().statusCode(200);
  }

  // U4
  @Test
  @TestSecurity(
      user = "stock-start-cancelled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-cancelled")})
  void anOrderCancelledOrPlacedMeanwhileRefusesItToo() throws SQLException {
    var s = shop("stock-start-cancelled");
    long order;
    try (Connection c = source.getConnection()) {
      order = s.order(c, "placed", line(s.kilo(), "2.5"));
    }
    order(order, "cancel", "{}").then().statusCode(200);
    StockApi.start(s.longganisa(), opening(s.loose(), "9", "2.5"))
        .then()
        .statusCode(409)
        .body("detail", is(CHANGED));
    try (Connection c = source.getConnection()) {
      s.order(c, "placed", line(s.kilo(), "1.25"));
    }
    var before = stored(s);
    StockApi.start(s.longganisa(), opening(s.loose(), "9", "0"))
        .then()
        .statusCode(409)
        .body("detail", is(CHANGED));
    assertEquals(before, stored(s));
    StockApi.start(s.longganisa(), opening(s.loose(), "9", "1.250")).then().statusCode(200);
  }

  // Plan PI15, A-K1 and B-ST6
  @Test
  @TestSecurity(
      user = "stock-start-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-branch")})
  void eachVariantIsCountedOnceAtEachBranch() throws SQLException {
    var s = shop("stock-start-branch");
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
    }
    var before = stored(s);
    String smallAtMain = StockApi.at(main, opening(s.small(), "40", "0"));
    String largeAtMain = StockApi.at(main, opening(s.large(), "4", "0"));
    String smallAtCebu = StockApi.at(cebu, opening(s.small(), "7", "0"));
    String largeAtCebu = StockApi.at(cebu, opening(s.large(), "0", "0"));
    refused(StockApi.start(s.tocino(), smallAtMain, largeAtMain), "counts", EVERY);
    refused(
        StockApi.start(s.tocino(), smallAtMain, largeAtMain, smallAtCebu, smallAtCebu),
        "counts",
        EVERY);
    assertEquals(before, stored(s));

    StockApi.start(s.tocino(), largeAtCebu, smallAtMain, smallAtCebu, largeAtMain)
        .then()
        .statusCode(200)
        .body("variants.branchId", contains((int) main, (int) cebu, (int) main, (int) cebu))
        .body("variants.onHand", contains(40, 7, 4, 0));
    StockApi.movements(s.small(), "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("opening", "opening"))
        .body("items.branchId", containsInAnyOrder((int) main, (int) cebu));
  }

  // Plan PI15, B-ST6 and the start's row of B-BR7
  @Test
  @TestSecurity(
      user = "stock-start-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-closed")})
  void aClosedBranchIsNotCountedAndStartsFromNothing() throws SQLException {
    var s = shop("stock-start-closed");
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
    }
    String atMain = StockApi.at(main, opening(s.plain(), "40", "0"));
    String atCebu = StockApi.at(cebu, opening(s.plain(), "7", "0"));
    StockApi.start(s.puto(), atMain, atCebu).then().statusCode(200);
    StockApi.stop(s.puto()).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, cebu);
    }
    var before = stored(s);
    refused(StockApi.start(s.puto(), atMain, atCebu), "counts", EVERY);
    refused(StockApi.start(s.puto(), atCebu), "counts", EVERY);
    assertEquals(before, stored(s));

    StockApi.start(s.puto(), atMain)
        .then()
        .statusCode(200)
        .body("variants.branchId", contains((int) main))
        .body("variants.onHand", contains(40));
    try (Connection c = source.getConnection()) {
      assertEquals("0", BranchFixtures.onHand(c, cebu, s.plain()));
      assertEquals(
          List.of("opening 40 40", "opening 7 7", "opening 0 40", "opening -7 0"),
          StockShop.movements(c, s.plain()));
      assertEquals(List.of("level 0", "level 0"), StockShop.outOfStep(c, s.plain()));
    }
  }

  // Plan PI15, B-ST6
  @Test
  @TestSecurity(
      user = "stock-start-many",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-start-many")})
  void aProductOfManyVariantsIsCountedAtEveryBranch() throws SQLException {
    var s = shop("stock-start-many");
    List<String> counts = new ArrayList<>();
    try (Connection c = source.getConnection()) {
      List<Long> variants = new ArrayList<>(List.of(s.plain()));
      for (int i = 2; i <= 11; i++)
        variants.add(CatalogFixtures.variant(c, s.puto(), "Size " + i, "50"));
      for (long branch :
          new long[] {BranchFixtures.first(c, s.tenant()), BranchFixtures.cebu(c, s.tenant())})
        for (long variant : variants)
          counts.add(StockApi.at(branch, opening(variant, "1", "0")));
    }
    StockApi.start(s.puto(), counts.toArray(String[]::new))
        .then()
        .statusCode(200)
        .body("variants", hasSize(22));
  }
}
