package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * An owner's save of the business waits for the business row and acts on what it holds after the
 * wait: it takes the row for writing before it reads it, so it never writes back the order and
 * quote numbers, the window or the settings that were read before another request committed.
 * Each test holds the row the way a placement does, changes it, commits once the save is
 * waiting, and checks what is stored.
 */
@QuarkusTest
class BusinessSaveLockApiTest {
  @Inject AgroalDataSource source;

  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  private static Supplier<Response> put(String path, String body) {
    return () -> given().basePath("").contentType("application/json").body(body).put(path);
  }

  private Map<String, Object> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.one(
          c,
          "SELECT name, cutoff::text AS cutoff, delivery_days::text AS days,"
              + " order_window_start::text AS start, order_window_end::text AS finish,"
              + " restricted_days::text AS closed, next_order_number AS orders,"
              + " next_quote_number AS quotes FROM business WHERE id = ?",
          tenant);
    }
  }

  /** Another request that holds the business row: 41 orders and 6 quotes numbered, then committed. */
  private static BlockedRequest.Held numberingElsewhere(
      DiscrepancyFixtures.Shop s, String extraSet) {
    return holder -> {
      TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", s.tenant());
      TestSql.execute(
          holder,
          "UPDATE business SET next_order_number = next_order_number + 41,"
              + " next_quote_number = next_quote_number + 6"
              + extraSet
              + " WHERE id = ?",
          s.tenant());
    };
  }

  @Test
  @TestSecurity(
      user = "save-lock-settings",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "save-lock-settings")})
  void savingSettingsKeepsTheNumbersAndTheWindowThatCommittedWhileItWaited() throws Exception {
    var s = shop("save-lock-settings");
    var elsewhere =
        numberingElsewhere(
            s,
            ", order_window_start = '08:00', order_window_end = '17:00',"
                + " restricted_days = '{7}'");

    var response =
        BlockedRequest.whileHeld(
            source,
            elsewhere,
            true,
            put(
                "/api/settings",
                "{\"name\":\"Nena's\",\"cutoff\":\"15:00\",\"deliveryDays\":[1,2,3]}"));
    response.then().statusCode(200);

    var row = stored(s.tenant());
    assertAll(
        () -> assertEquals(42L, row.get("orders"), "next_order_number"),
        () -> assertEquals(7L, row.get("quotes"), "next_quote_number"),
        () -> assertEquals("08:00:00", row.get("start"), "order_window_start"),
        () -> assertEquals("17:00:00", row.get("finish"), "order_window_end"),
        () -> assertEquals("{7}", row.get("closed"), "restricted_days"),
        () -> assertEquals("Nena's", row.get("name"), "the save itself"),
        () -> assertEquals("15:00:00", row.get("cutoff"), "the save itself"),
        () -> assertEquals("{1,2,3}", row.get("days"), "the save itself"),
        () -> assertEquals("08:00:00", response.jsonPath().getString("orderWindowStart"), "answer"));
  }

  @Test
  @TestSecurity(
      user = "save-lock-window",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "save-lock-window")})
  void savingTheWindowKeepsTheNumbersAndTheSettingsThatCommittedWhileItWaited() throws Exception {
    var s = shop("save-lock-window");
    var elsewhere =
        numberingElsewhere(
            s, ", name = 'Renamed elsewhere', cutoff = '15:00', delivery_days = '{1,2,3}'");

    var response =
        BlockedRequest.whileHeld(
            source,
            elsewhere,
            true,
            put(
                "/api/settings/order-window",
                "{\"start\":\"08:00\",\"end\":\"17:00\",\"restrictedDays\":[7]}"));
    response.then().statusCode(200);

    var row = stored(s.tenant());
    assertAll(
        () -> assertEquals(42L, row.get("orders"), "next_order_number"),
        () -> assertEquals(7L, row.get("quotes"), "next_quote_number"),
        () -> assertEquals("Renamed elsewhere", row.get("name"), "name"),
        () -> assertEquals("15:00:00", row.get("cutoff"), "cutoff"),
        () -> assertEquals("{1,2,3}", row.get("days"), "delivery_days"),
        () -> assertEquals("08:00:00", row.get("start"), "the save itself"),
        () -> assertEquals("17:00:00", row.get("finish"), "the save itself"),
        () -> assertEquals("{7}", row.get("closed"), "the save itself"),
        () -> assertEquals("Renamed elsewhere", response.jsonPath().getString("name"), "answer"));
  }
}
