package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.SQLException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import ph.com.ridgewell.county.TestClock;

/**
 * The 16:00 Manila delivery cut-off through HTTP, at pinned instants. The expected dates are the
 * ones {@code DomainRulesTest} gives for the same instants: the cut-off instant itself is already
 * after the cut-off.
 */
@QuarkusTest
class CutoffApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private DiscrepancyFixtures.Shop shop(String subject, String cutoff) throws SQLException {
    try (var c = source.getConnection()) {
      var shop = DiscrepancyFixtures.shop(c, subject);
      TestSql.execute(c, "UPDATE branch SET cutoff=?::time WHERE tenant_id=?", cutoff, shop.tenant());
      return shop;
    }
  }

  @ParameterizedTest(name = "{0} Manila gives {1}")
  @CsvSource({
    "2026-11-16T15:59:59.999999, 2026-11-17",
    "2026-11-16T16:00:00,        2026-11-18",
    "2026-11-16T16:00:00.000001, 2026-11-18"
  })
  void catalogAndPlacementAgreeOnTheDeliveryDateAroundTheCutoff(String local, String expected)
      throws SQLException {
    var s = shop("cutoff-instants-" + local, "16:00");
    clock.pin(manila(local));

    assertEquals(expected, ClockFixtures.catalog(s).getString("deliveryDate"));
    var placed = ClockFixtures.place(s);
    assertEquals(expected, placed.getString("deliveryDate"));
    assertEquals(manila(local).toString(), placed.getString("placedAt"));
  }

  @ParameterizedTest(name = "a 00:00 cut-off at {0} Manila gives {1}")
  @CsvSource({
    "2026-11-16T00:00:00,        2026-11-18",
    "2026-11-16T23:59:59.999999, 2026-11-18"
  })
  void aMidnightCutoffNeverSelectsTomorrow(String local, String expected) throws SQLException {
    var s = shop("cutoff-midnight-" + local, "00:00");
    clock.pin(manila(local));

    assertEquals(expected, ClockFixtures.catalog(s).getString("deliveryDate"));
    assertEquals(expected, ClockFixtures.place(s).getString("deliveryDate"));
  }

  @Test
  void aTimeSuppliedByTheCallerDoesNotMoveTheCutoffOrTheRecordedTime() throws SQLException {
    var s = shop("cutoff-caller-time", "16:00");
    clock.pin(manila("2026-11-16T10:00:00"));

    var placed =
        ClockFixtures.json()
            .header("Date", "Mon, 23 Nov 2026 12:00:00 GMT")
            .header("X-Now", "2026-11-23T12:00:00Z")
            .body(
                ClockFixtures.placeBody(
                    s,
                    ",\"now\":\"2026-11-23T12:00:00Z\",\"placedAt\":\"2026-11-23T12:00:00Z\","
                        + "\"clock\":\"2026-11-23T12:00:00Z\""))
            .post("/api/order/" + s.rosaToken() + "/orders")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();

    assertEquals("2026-11-17", placed.getString("deliveryDate"));
    assertEquals(manila("2026-11-16T10:00:00").toString(), placed.getString("placedAt"));
  }
}
