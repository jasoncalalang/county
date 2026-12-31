package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.ProductionApi.and;
import static ph.com.ridgewell.county.api.ProductionApi.made;
import static ph.com.ridgewell.county.api.ProductionApi.moved;
import static ph.com.ridgewell.county.api.RecipeShop.part;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Which lot what was made enters, and which lots what went in leaves (plan PI13, B17 and B37). */
@QuarkusTest
class ProductionLotApiTest {
  /** The Manila date of the pinned clock, at an hour when it is still the day before in UTC. */
  private static final LocalDate TODAY = LocalDate.of(2027, 2, 14);

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinClock() {
    clock.pin(manila(TODAY + "T07:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** The shop with lots of its Tocino, of which nothing is on hand. */
  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var r = RecipeShop.make(c, subject);
      StockShop.lots(c, r.shop().tocino());
      return r;
    }
  }

  /** The run with the lot what it made is in; null for a field that is not sent. */
  private static String inLot(String body, String code, LocalDate expiresOn) {
    String coded = code == null ? body : and(body, "lotCode", "\"" + code + "\"");
    return expiresOn == null ? coded : and(coded, "expiresOn", "\"" + expiresOn + "\"");
  }

  private List<String> movedBy(String body) throws SQLException {
    long run = ProductionApi.record(body).then().statusCode(201).extract().jsonPath().getLong("id");
    try (Connection c = source.getConnection()) {
      return moved(c, run);
    }
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ProductionApi.stored(c, s);
    }
  }

  /** The lots of a variant, by id, as {@code "code expiry on-hand"}. */
  private List<String> lots(long variant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
              c,
              "SELECT t.code || ' ' || coalesce(t.expires_on::text, 'none') || ' ' ||"
                  + " trim_scale(t.on_hand) AS l FROM stock_lot t JOIN stock_level v ON v.id ="
                  + " t.level_id WHERE v.variant_id = ? ORDER BY t.id",
              variant)
          .stream()
          .map(row -> (String) row.get("l"))
          .toList();
    }
  }

  // B17
  @Test
  @TestSecurity(
      user = "production-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-lot")})
  void whatWasMadeEntersTheLotOfItsCodeAndExpiryFoundOrMade() throws SQLException {
    var s = shop("production-lot").shop();
    var march = TODAY.plusDays(28);
    try (Connection c = source.getConnection()) {
      StockShop.lot(c, s.small(), "A1", march.toString(), "5");
    }
    var answer = ProductionApi.record(inLot(made(s.small(), "96"), " A1\u00a0 ", march));
    answer.then().statusCode(201).body("lotCode", is("A1")).body("expiresOn", is("2027-03-14"));
    ProductionApi.run(answer.jsonPath().getLong("id"))
        .then()
        .body("lotCode", is("A1"))
        .body("expiresOn", is("2027-03-14"));
    assertEquals(List.of("A1 2027-03-14 101"), lots(s.small()));
    // The code with another day, or with none, is another lot; so is the day alone.
    ProductionApi.record(inLot(made(s.small(), "1"), "A1", null))
        .then()
        .statusCode(201)
        .body("lotCode", is("A1"))
        .body("expiresOn", nullValue());
    ProductionApi.record(inLot(made(s.small(), "2"), null, march))
        .then()
        .statusCode(201)
        .body("lotCode", is(""))
        .body("expiresOn", is("2027-03-14"));
    assertEquals(
        List.of("A1 2027-03-14 101", "A1 none 1", " 2027-03-14 2"), lots(s.small()));
    assertEquals(
        List.of("produced Tocino B2 3"), movedBy(inLot(made(s.small(), "3"), "B2", null)));
    // The 500 g has lots of its own.
    movedBy(inLot(made(s.large(), "4"), "A1", march));
    assertEquals(List.of("A1 2027-03-14 4"), lots(s.large()));
  }

  // B17
  @Test
  @TestSecurity(
      user = "production-lot-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-lot-refused")})
  void aLotThatCannotBeIsRefusedOnTheFieldOfTheRun() throws SQLException {
    var r = shop("production-lot-refused");
    var s = r.shop();
    String run = made(s.small(), "96", part(r.pork().variant(), "20"));
    var neither = Map.of("lotCode", "Give a lot code or an expiry date");
    var year = Map.of("expiresOn", "Check the year");
    var refused = new LinkedHashMap<String, Map<String, String>>();
    refused.put(run, neither);
    refused.put(inLot(run, "", null), neither);
    refused.put(inLot(run, " \u00a0 ", null), neither);
    refused.put(inLot(run, "A1", LocalDate.of(1999, 12, 31)), year);
    refused.put(inLot(run, null, TODAY.plusYears(10).plusDays(1)), year);
    var none = "Lots are not tracked for this product";
    // Longganisa is not tracked at all, and Pork is tracked without lots.
    for (long variant : new long[] {s.loose(), r.pork().variant()}) {
      refused.put(inLot(made(variant, "1"), "A1", null), Map.of("lotCode", none));
      refused.put(inLot(made(variant, "1"), null, TODAY), Map.of("expiresOn", none));
      refused.put(
          inLot(made(variant, "1"), "A1", TODAY), Map.of("lotCode", none, "expiresOn", none));
    }
    var before = stored(s);
    for (var each : refused.entrySet())
      ProductionApi.record(each.getKey())
          .then()
          .statusCode(422)
          .body("errors", is(each.getValue()));
    for (String code : List.of("x".repeat(41), "x".repeat(400)))
      ProductionApi.record(inLot(run, code, null))
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("lotCode"));
    for (String day : List.of("\"2027-02-30\"", "\"\"", "20270214"))
      ProductionApi.record(and(run, "expiresOn", day))
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("expiresOn"));
    assertEquals(before, stored(s));
  }

  // B17
  @Test
  @TestSecurity(
      user = "production-lot-bounds",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-lot-bounds")})
  void aDayAtEitherBoundAndOneAlreadyPastAreTaken() throws SQLException {
    var r = shop("production-lot-bounds");
    long small = r.shop().small();
    for (LocalDate day :
        List.of(LocalDate.of(2000, 1, 1), TODAY.minusDays(1), TODAY.plusYears(10)))
      ProductionApi.record(inLot(made(small, "1"), null, day))
          .then()
          .statusCode(201)
          .body("expiresOn", is(day.toString()));
    ProductionApi.record(inLot(made(small, "1"), "x".repeat(40), null)).then().statusCode(201);
    // A field said to be nothing is not one, for a product without lots too.
    ProductionApi.record(
            and(and(made(r.pork().variant(), "1"), "lotCode", "null"), "expiresOn", "null"))
        .then()
        .statusCode(201)
        .body("lotCode", is(""))
        .body("expiresOn", nullValue());
  }

  // B17
  @Test
  @TestSecurity(
      user = "production-lot-midnight",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-lot-midnight")})
  void aMinuteBeforeMidnightTheBoundAndThePickAreOfThatDay() throws SQLException {
    var r = shop("production-lot-midnight");
    long pork = r.pork().variant();
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, r.pork().product());
      StockShop.lot(c, pork, "Yesterday", TODAY.minusDays(1).toString(), "9");
      StockShop.lot(c, pork, "Today", TODAY.toString(), "9");
    }
    clock.pin(manila(TODAY + "T23:59:00"));
    ProductionApi.record(
            inLot(made(r.shop().small(), "1"), null, TODAY.plusYears(10).plusDays(1)))
        .then()
        .statusCode(422);
    assertEquals(
        List.of("produced Tocino  1", "used Pork Today -5"),
        movedBy(inLot(made(r.shop().small(), "1", part(pork, "5")), null, TODAY.plusYears(10))));
  }

  // B17
  @Test
  @TestSecurity(
      user = "production-lot-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-lot-again")})
  void aRunSentAgainIsTheSameAfterItsLotIsCorrectedAndAnotherLotIsAnotherRun()
      throws SQLException {
    var s = shop("production-lot-again").shop();
    var day = TODAY.plusDays(6);
    UUID key = UUID.randomUUID();
    String rightful = inLot(made(s.small(), "96", key), "A1", day);
    String first = ProductionApi.record(rightful).then().statusCode(201).extract().asString();
    long lot;
    try (Connection c = source.getConnection()) {
      lot = TestSql.id(TestSql.one(c, "SELECT id FROM stock_lot WHERE tenant_id = ?", s.tenant()));
    }
    LotApi.correct(lot, "A7", "2027-02-21").then().statusCode(200);
    var before = stored(s);
    for (String again : List.of(rightful, inLot(made(s.small(), "96", key), " A1 ", day)))
      assertEquals(first, ProductionApi.record(again).then().statusCode(200).extract().asString());
    for (String other :
        List.of(
            inLot(made(s.small(), "96", key), "A7", LocalDate.of(2027, 2, 21)),
            inLot(made(s.small(), "96", key), "a1", day),
            inLot(made(s.small(), "96", key), "A1", null),
            inLot(made(s.small(), "96", key), null, day),
            inLot(made(s.small(), "96", key), "A1", day.plusDays(1)),
            made(s.small(), "96", key)))
      ProductionApi.record(other)
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"));
    assertEquals(before, stored(s));
  }

  // B17
  @Test
  @TestSecurity(
      user = "production-lot-first",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-lot-first")})
  void whatWentInLeavesTheLotsThatExpireFirstAndNeverAnExpiredOne() throws SQLException {
    var r = shop("production-lot-first");
    long pork = r.pork().variant();
    try (Connection c = source.getConnection()) {
      StockShop.track(c, pork, "10");
      StockShop.lots(c, r.pork().product());
      StockShop.lot(c, pork, "Late", TODAY.plusDays(15).toString(), "5");
      StockShop.lot(c, pork, "Old", TODAY.minusDays(1).toString(), "4");
      StockShop.lot(c, pork, "Soon", TODAY.toString(), "3");
    }
    assertEquals(
        List.of(
            "produced Tocino A1 96",
            "used Pork Soon -3",
            "used Pork Late -5",
            "used Pork none -4"),
        movedBy(inLot(made(r.shop().small(), "96", part(pork, "12")), "A1", null)));
    try (Connection c = source.getConnection()) {
      var level =
          TestSql.one(
              c, "SELECT trim_scale(on_hand)::text AS n FROM stock_level WHERE variant_id = ?", pork);
      assertEquals("10", level.get("n"));
    }
    assertEquals(
        List.of("Late 2027-03-01 0", "Old 2027-02-13 4", "Soon 2027-02-14 0"), lots(pork));
  }

  // B37
  @Test
  @TestSecurity(
      user = "production-lot-fifty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-lot-fifty")})
  void aFiftyFirstLotWithStockRefusesTheRunAndOneOfTheFiftyTakesIt() throws SQLException {
    var r = shop("production-lot-fifty");
    var s = r.shop();
    try (Connection c = source.getConnection()) {
      StockShop.fiftyLots(c, s.small());
    }
    String run = made(s.small(), "96", part(r.pork().variant(), "20"));
    var before = stored(s);
    ProductionApi.record(inLot(run, "L51", null))
        .then()
        .statusCode(409)
        .body("detail", is("This variant already has 50 lots with stock"));
    assertEquals(before, stored(s));
    assertEquals(
        List.of("produced Tocino L50 96", "used Pork none -20"), movedBy(inLot(run, "L50", null)));
  }

  // Plan PI15, B-PR1
  @Test
  @TestSecurity(
      user = "production-lot-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-lot-branch")})
  void whatIsMadeAtABranchMovesTheLotsOfNoOther() throws SQLException {
    var r = shop("production-lot-branch");
    var s = r.shop();
    long pork = r.pork().variant();
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, r.tenant());
      cebu = BranchFixtures.cebu(c, r.tenant());
      StockShop.lots(c, r.pork().product());
      StockShop.lotAt(c, BranchFixtures.level(c, main, pork), "P1", "2027-02-20", "9");
      StockShop.lotAt(c, BranchFixtures.level(c, cebu, pork), "P1", "2027-03-20", "9");
      StockShop.lotAt(c, BranchFixtures.level(c, main, s.small()), "A1", null, "5");
    }
    String run = inLot(made(s.small(), "48", part(pork, "4")), "A1", null);
    assertEquals(
        List.of("produced Tocino A1 48", "used Pork P1 -4"), movedBy(StockApi.at(cebu, run)));
    assertEquals(List.of("P1 2027-02-20 9", "P1 2027-03-20 5"), lots(pork));
    assertEquals(List.of("A1 none 5", "A1 none 48"), lots(s.small()));
    try (Connection c = source.getConnection()) {
      assertEquals("9", BranchFixtures.onHand(c, main, pork));
      assertEquals("5", BranchFixtures.onHand(c, cebu, pork));
      assertEquals("5", BranchFixtures.onHand(c, main, s.small()));
      assertEquals("48", BranchFixtures.onHand(c, cebu, s.small()));
    }
  }
}
