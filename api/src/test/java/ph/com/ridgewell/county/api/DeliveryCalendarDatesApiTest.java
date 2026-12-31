package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.DiscrepancyFixtures.Shop;

/**
 * The delivery calendar dates every new order (plan PI7, P1 to P10 and Q1): the price list and a
 * placement agree, the date is computed again at submit, and nothing the reseller sends moves it.
 * Shops deliver on all seven days with a 16:00 cut-off; Mon 16 Nov 2026 10:00 Manila dates an
 * order for Tue 17 unless Tue 17 is a day without delivery.
 */
@QuarkusTest
class DeliveryCalendarDatesApiTest {
  private static final String MONDAY = "2026-11-16T10:00:00";
  private static final String NOTE = "Supplier strike";

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  private void closeDay(Shop s, String date) throws SQLException {
    try (Connection c = source.getConnection()) {
      CalendarFixtures.closeDay(c, s.tenant(), date, NOTE);
    }
  }

  private Shop shopWithCutoff(String subject, int day, String time) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, subject);
      CalendarFixtures.cutoff(c, s.tenant(), day, time);
      return s;
    }
  }

  private static Response catalogOf(String token) {
    return given().basePath("").get("/api/order/" + token);
  }

  /** An order of {@code quantity} packs by the reseller behind {@code token}, with this key. */
  private static Response place(String token, Shop s, int quantity, UUID key, String extra) {
    return ClockFixtures.json()
        .body(
            "{\"lines\":[{"
                + baseOf(s.ham())
                + ",\"quantity\":"
                + quantity
                + "}],\"idempotencyKey\":\""
                + key
                + "\""
                + extra
                + "}")
        .post("/api/order/" + token + "/orders");
  }

  private static Response place(Shop s, int quantity) {
    return place(s.rosaToken(), s, quantity, UUID.randomUUID(), "");
  }

  private Map<String, Object> stored(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.one(
          c, "SELECT delivery_date::text AS date, status FROM sales_order WHERE id = ?", order);
    }
  }

  // P1
  @Test
  void aDayWithoutDeliveryMovesThePriceListAndAPlacementToTheNextDeliveryDay() throws SQLException {
    var open = shop("calendar-dates-open");
    var closed = shop("calendar-dates-closed");
    closeDay(closed, "2026-11-17");
    clock.pin(manila(MONDAY));

    assertEquals("2026-11-17", ClockFixtures.catalog(open).getString("deliveryDate"));
    assertEquals("2026-11-17", ClockFixtures.place(open).getString("deliveryDate"));

    var catalog = catalogOf(closed.rosaToken()).then().statusCode(200).extract();
    assertEquals("2026-11-18", catalog.jsonPath().getString("deliveryDate"));
    assertEquals("2026-11-18", ClockFixtures.place(closed).getString("deliveryDate"));
    Map<String, Object> keys = catalog.jsonPath().getMap("$");
    assertEquals(
        new TreeSet<>(
            Set.of(
                "businessName",
                "resellerName",
                "deliveryDate",
                "cutoff",
                "orderingOpen",
                "opensAt",
                "closesAt",
                "products",
                "recentOrders")),
        new TreeSet<>(keys.keySet()));
    assertFalse(catalog.asString().contains(NOTE), "the price list carries no note");
  }

  // P6
  @Test
  void aDateCutoffDaysOrDaysWithoutDeliveryInThePlacementBodyChangeNothing() throws SQLException {
    var s = shop("calendar-dates-body");
    closeDay(s, "2026-11-17");
    clock.pin(manila(MONDAY));

    for (String date : new String[] {"2026-11-17", "2026-11-15"})
      place(
              s.rosaToken(),
              s,
              1,
              UUID.randomUUID(),
              ",\"deliveryDate\":\""
                  + date
                  + "\",\"cutoff\":\"23:59\",\"deliveryDays\":[2],\"blackouts\":[]")
          .then()
          .statusCode(201)
          .body("deliveryDate", is("2026-11-18"));
  }

  // P7
  @Test
  void aDayClosedAfterThePriceListWasShownIsSkippedAtSubmit() throws SQLException {
    var s = shop("calendar-dates-submit");
    clock.pin(manila(MONDAY));
    assertEquals("2026-11-17", ClockFixtures.catalog(s).getString("deliveryDate"));

    closeDay(s, "2026-11-17");
    var placed = ClockFixtures.place(s);

    assertEquals("2026-11-18", placed.getString("deliveryDate"));
    assertEquals("2026-11-18", stored(placed.getLong("id")).get("date"));
  }

  // P8
  @Test
  void aReplayedKeyReturnsTheOriginalOrderAndANewKeyIsDatedByTheCalendar() throws SQLException {
    var s = shop("calendar-dates-replay");
    clock.pin(manila(MONDAY));
    UUID key = UUID.randomUUID();
    long first =
        place(s.rosaToken(), s, 1, key, "")
            .then()
            .statusCode(201)
            .body("deliveryDate", is("2026-11-17"))
            .extract()
            .jsonPath()
            .getLong("id");

    closeDay(s, "2026-11-17");

    place(s.rosaToken(), s, 1, key, "")
        .then()
        .statusCode(200)
        .body("id", is((int) first))
        .body("deliveryDate", is("2026-11-17"));
    place(s, 1).then().statusCode(201).body("deliveryDate", is("2026-11-18"));
  }

  // P9
  @Test
  void theMinimumIsTalliedAgainstTheDateTheOrderGets() throws SQLException {
    var s = shop("calendar-dates-minimum");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product SET min_order_quantity = 5 WHERE id = ?", s.ham());
    }
    clock.pin(manila(MONDAY));
    long first =
        place(s, 5)
            .then()
            .statusCode(201)
            .body("deliveryDate", is("2026-11-17"))
            .extract()
            .jsonPath()
            .getLong("id");

    closeDay(s, "2026-11-17");

    place(s, 1)
        .then()
        .statusCode(422)
        .body(
            "errors.'lines[0].quantity'",
            is(
                "Hamonado has a minimum of 5 pack per delivery date; this order brings you to 1"
                    + " pack for 2026-11-18"));
    JsonPath catalog = ClockFixtures.catalog(s);
    assertEquals("2026-11-18", catalog.getString("deliveryDate"));
    assertEquals(
        0f,
        catalog.getFloat("products.find { it.id == " + s.ham() + " }.orderedQuantity"));
    place(s, 5).then().statusCode(201).body("deliveryDate", is("2026-11-18"));
    assertEquals(Map.of("date", "2026-11-17", "status", "placed"), stored(first));
  }

  // P10
  @Test
  void aDayWithoutDeliveryStopsDeliveryNotOrdering() throws SQLException {
    var s = shop("calendar-dates-window");
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "UPDATE business SET order_window_start = '08:00', order_window_end = '17:00' WHERE id = ?",
          s.tenant());
    }
    clock.pin(manila(MONDAY));
    JsonPath before = ClockFixtures.catalog(s);

    closeDay(s, "2026-11-16");
    closeDay(s, "2026-11-17");

    JsonPath after = ClockFixtures.catalog(s);
    for (String key : new String[] {"orderingOpen", "opensAt", "closesAt"})
      assertEquals(before.getString(key), after.getString(key), key);
    place(s, 1).then().statusCode(201).body("deliveryDate", is("2026-11-18"));

    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE business SET restricted_days = '{1}' WHERE id = ?", s.tenant());
    }
    place(s, 1).then().statusCode(422).body("detail", is("Ordering is closed"));
  }

  // P2
  @ParameterizedTest(name = "a Friday cut-off of 12:00 at {0} Manila gives {1}, cut-off {2}")
  @CsvSource({
    "2026-11-20T11:59:59.999999, 2026-11-21, 12:00:00",
    "2026-11-20T12:00:00,        2026-11-22, 12:00:00",
    "2026-11-20T12:00:00.000001, 2026-11-22, 12:00:00",
    "2026-11-19T15:59:59.999999, 2026-11-20, 16:00:00"
  })
  void aWeekdaysCutoffDatesThePriceListAndAPlacementOnThatWeekday(
      String local, String expected, String cutoff) throws SQLException {
    var s = shopWithCutoff("calendar-dates-friday-" + local, 5, "12:00");
    clock.pin(manila(local));

    JsonPath catalog = ClockFixtures.catalog(s);
    assertEquals(expected, catalog.getString("deliveryDate"));
    assertEquals(cutoff, catalog.getString("cutoff"));
    assertEquals(expected, ClockFixtures.place(s).getString("deliveryDate"));
  }

  // P3
  @ParameterizedTest(name = "a Saturday cut-off of {0} at {1} Manila gives {2}")
  @CsvSource({
    "06:00, 2026-11-21T07:00:00,        2026-11-23",
    "06:00, 2026-11-21T05:59:59.999999, 2026-11-22",
    "00:00, 2026-11-20T23:59:59.999999, 2026-11-22",
    "00:00, 2026-11-21T00:00:00,        2026-11-23"
  })
  void theManilaDayDecidesWhichWeekdaysCutoffApplies(String cutoff, String local, String expected)
      throws SQLException {
    var s = shopWithCutoff("calendar-dates-saturday-" + cutoff + "-" + local, 6, cutoff);
    clock.pin(manila(local));

    assertEquals(expected, ClockFixtures.catalog(s).getString("deliveryDate"));
    assertEquals(expected, ClockFixtures.place(s).getString("deliveryDate"));
  }

  private Shop shopWithRosasDays(String subject, String days) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, subject);
      CalendarFixtures.resellerDays(c, s.rosa(), days);
      return s;
    }
  }

  private static String benDate(Shop s) {
    return catalogOf(s.benToken()).then().statusCode(200).extract().jsonPath().getString("deliveryDate");
  }

  // P4
  @Test
  void aResellersDaysLimitTheBusinessesForThemAloneAndNeverLeaveThemNone() throws SQLException {
    var s = shopWithRosasDays("calendar-dates-rosa-wed", "{3}");
    clock.pin(manila(MONDAY));

    assertEquals("2026-11-18", ClockFixtures.catalog(s).getString("deliveryDate"));
    assertEquals("2026-11-18", ClockFixtures.place(s).getString("deliveryDate"));
    assertEquals("2026-11-17", benDate(s));
    place(s.benToken(), s, 1, UUID.randomUUID(), "")
        .then()
        .statusCode(201)
        .body("deliveryDate", is("2026-11-17"));

    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE branch SET delivery_days = '{1,2}' WHERE tenant_id = ?", s.tenant());
    }
    assertEquals("2026-11-17", ClockFixtures.catalog(s).getString("deliveryDate"));
    assertEquals("2026-11-17", ClockFixtures.place(s).getString("deliveryDate"));
  }

  // P5
  @Test
  void aDayWithoutDeliveryOnAResellersOnlyDayMovesThemAWeek() throws SQLException {
    var s = shopWithRosasDays("calendar-dates-rosa-wed-closed", "{3}");
    closeDay(s, "2026-11-18");
    clock.pin(manila(MONDAY));

    assertEquals("2026-11-25", ClockFixtures.catalog(s).getString("deliveryDate"));
    assertEquals("2026-11-25", ClockFixtures.place(s).getString("deliveryDate"));
    assertEquals("2026-11-17", benDate(s));
  }

  // Q1
  @Test
  @TestSecurity(
      user = "calendar-dates-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-dates-quote")})
  void aQuoteEstimatesByTheResellersCalendarAndItsOrderIsDatedWhenAccepted() throws SQLException {
    var s = shopWithRosasDays("calendar-dates-quote", "{3}");
    clock.pin(manila(MONDAY));
    long quote =
        ClockFixtures.json()
            .body(
                "{\"resellerId\":"
                    + s.rosa()
                    + ",\"lines\":[{"
                    + baseOf(s.ham())
                    + ",\"quantity\":10}],\"expiresOn\":\"2026-11-30\"}")
            .post("/api/quotes")
            .then()
            .statusCode(201)
            .body("deliveryDate", is("2026-11-18"))
            .extract()
            .jsonPath()
            .getLong("id");
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);

    closeDay(s, "2026-11-18");

    given()
        .basePath("")
        .get("/api/quotes/" + quote)
        .then()
        .statusCode(200)
        .body("deliveryDate", is("2026-11-18"));
    ClockFixtures.json()
        .body(
            "{\"idempotencyKey\":\""
                + UUID.randomUUID()
                + "\",\"deliveryDate\":\"2026-11-18\"}")
        .post("/api/order/" + s.rosaToken() + "/quotes/" + quote + "/accept")
        .then()
        .statusCode(201)
        .body("deliveryDate", is("2026-11-25"));
  }
}
