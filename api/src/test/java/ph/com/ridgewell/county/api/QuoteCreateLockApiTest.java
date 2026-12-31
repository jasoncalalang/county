package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;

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
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * An owner's creation of a quote waits for the business row and acts on what it holds after the
 * wait: it does not read the business before it holds the lock, so the quote number, the delivery
 * date and the counters it writes back come from the committed row, not from a copy read before
 * another request committed. Each test holds the row the way a placement does, changes it,
 * commits once the create is waiting, and checks what is stored.
 */
@QuarkusTest
class QuoteCreateLockApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  private static Supplier<Response> create(DiscrepancyFixtures.Shop s) {
    return () ->
        given()
            .basePath("")
            .contentType("application/json")
            .body(
                "{\"resellerId\":"
                    + s.rosa()
                    + ",\"lines\":[{"
                    + baseOf(s.ham())
                    + ",\"quantity\":10}],\"expiresOn\":\"2027-01-15\"}")
            .post("/api/quotes");
  }

  /** Another request that holds the business row and changes it, then commits. */
  private static BlockedRequest.Held changingElsewhere(DiscrepancyFixtures.Shop s, String set) {
    return holder -> {
      TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", s.tenant());
      TestSql.execute(holder, "UPDATE business SET " + set + " WHERE id = ?", s.tenant());
    };
  }

  @Test
  @TestSecurity(
      user = "quote-create-lock-numbers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-create-lock-numbers")})
  void creatingAQuoteKeepsTheNumbersAndTheSettingsThatCommittedWhileItWaited() throws Exception {
    var s = shop("quote-create-lock-numbers");
    var elsewhere =
        changingElsewhere(
            s,
            "next_order_number = next_order_number + 41,"
                + " next_quote_number = next_quote_number + 41,"
                + " name = 'Renamed elsewhere'");

    var response = BlockedRequest.whileHeld(source, elsewhere, true, create(s));
    response.then().statusCode(201);

    Map<String, Object> row;
    List<Map<String, Object>> quotes;
    try (Connection c = source.getConnection()) {
      row =
          TestSql.one(
              c,
              "SELECT name, next_order_number AS orders, next_quote_number AS quotes"
                  + " FROM business WHERE id = ?",
              s.tenant());
      quotes =
          TestSql.rows(c, "SELECT number FROM quote WHERE tenant_id = ?", s.tenant());
    }
    assertAll(
        () -> assertEquals(42L, response.jsonPath().getLong("number"), "the quote's number"),
        () -> assertEquals(42L, row.get("orders"), "next_order_number"),
        () -> assertEquals(43L, row.get("quotes"), "next_quote_number"),
        () -> assertEquals("Renamed elsewhere", row.get("name"), "name"),
        () -> assertEquals(1, quotes.size(), "stored quotes"),
        () -> assertEquals(42L, quotes.get(0).get("number"), "the stored quote's number"));
  }

  @Test
  @TestSecurity(
      user = "quote-create-lock-days",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-create-lock-days")})
  void aQuoteCreatedAfterAWaitIsDatedByTheDeliveryDaysThatCommitted() throws Exception {
    var s = shop("quote-create-lock-days");
    // Monday 2026-11-16, 10:00, before the 16:00 cut-off: every day delivers, so the next one
    // is Tuesday the 17th; once only Saturday delivers, it is Saturday the 21st.
    clock.pin(manila("2026-11-16T10:00:00"));

    var response =
        BlockedRequest.whileHeld(
            source,
            holder -> {
              changingElsewhere(s, "name = 'Weekends only'").work(holder);
              TestSql.execute(
                  holder,
                  "UPDATE branch SET delivery_days = '{6}' WHERE tenant_id = ?",
                  s.tenant());
            },
            true,
            create(s));

    response.then().statusCode(201);
    assertEquals("2026-11-21", response.jsonPath().getString("deliveryDate"));
  }
}
