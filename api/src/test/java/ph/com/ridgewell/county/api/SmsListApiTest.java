package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SmsApi.list;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.domain.Wire;

/** What the owner is shown of the texts to resellers (plan PI19, C-L1). */
@QuarkusTest
class SmsListApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");
  private static final String ENUM =
      "components.schemas.SmsMessageView.properties.%s.enum";

  @Inject AgroalDataSource source;

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, owner);
    }
  }

  /** A text of Rosa's order that stands so; its id. */
  private long text(PaymentShop s, String state, String reason) throws SQLException {
    try (Connection c = source.getConnection()) {
      long id = SmsFixtures.waiting(c, s, s.rosa(), "confirmed", AT);
      TestSql.execute(
          c,
          "UPDATE sms_message SET state = ?, reason = ?, provider_ref = ? WHERE id = ?",
          state,
          reason,
          state.equals("sent") ? "987654321" : null,
          id);
      return id;
    }
  }

  // C-L1, T8
  @Test
  @TestSecurity(
      user = "sms-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-list")})
  void theTextsComeNewestFirstWithWhatTheyAreOfAndNoNumberOrWords() throws SQLException {
    var s = shop("sms-list");
    list("").then().statusCode(200).body("items", empty()).body("nextCursor", nullValue());
    long first = text(s, "sent", null);
    long second;
    try (Connection c = source.getConnection()) {
      second = SmsFixtures.waiting(c, s, s.ben(), "cancelled", AT.plusSeconds(1));
      TestSql.execute(c, "UPDATE reseller SET name = 'Ben Cruz' WHERE id = ?", s.ben().id());
    }
    list("")
        .then()
        .statusCode(200)
        .header("Cache-Control", "no-store")
        .body("size()", is(2))
        .body("nextCursor", nullValue())
        .body("items.id", contains((int) second, (int) first))
        .body("items.kind", contains("cancelled", "confirmed"))
        .body("items.state", contains("waiting", "sent"))
        .body("items.reason", contains(nullValue(), nullValue()))
        .body("items.at", contains("2026-12-31T02:00:01Z", "2026-12-31T02:00:00Z"))
        .body("items.orderId", contains((int) s.ben().placed(), (int) s.rosa().placed()))
        .body("items.orderNumber", contains(8, 4))
        .body("items.resellerId", contains((int) s.ben().id(), (int) s.rosa().id()))
        .body("items.resellerName", contains("Ben Cruz", "Rosa"))
        .body("items[0].size()", is(9))
        .body(not(containsString("9171234")))
        .body(not(containsString("987654321")));
  }

  // C-L1, C-O4: what was begun and not written down is not known, and is not "waiting" either.
  @Test
  @TestSecurity(
      user = "sms-list-states",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-list-states")})
  void eachTextSaysWhatBecameOfItAndWhyItWasNotSent() throws SQLException {
    var s = shop("sms-list-states");
    for (String state : List.of("sending", "unknown", "failed", "sent", "pending"))
      text(s, state, null);
    for (var reason : SmsRules.Reason.values()) text(s, "skipped", reason.wire());
    List<String> expected =
        new ArrayList<>(
            List.of("unknown null", "unknown null", "failed null", "sent null", "waiting null"));
    for (var reason : SmsRules.Reason.values()) expected.add("not_sent " + reason.wire());
    var page = list("").then().statusCode(200).extract().jsonPath();
    List<String> shown = new ArrayList<>();
    for (int i = 0; i < page.getList("items").size(); i++)
      shown.add(page.get("items[" + i + "].state") + " " + page.get("items[" + i + "].reason"));
    assertEquals(expected.reversed(), shown);
  }

  // C-L1
  @Test
  @TestSecurity(
      user = "sms-list-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-list-pages")})
  void aCursorGoesOnWhereThePageBeforeEndedAndALongPageAsksNoMoreOfTheDatabase()
      throws SQLException {
    var s = shop("sms-list-pages");
    List<Long> ids = new ArrayList<>();
    ids.add(text(s, "sent", null));
    int ofOne = CountStatementHook.statementsOf(() -> list("").then().statusCode(200));
    for (int i = 0; i < 50; i++) ids.add(text(s, "sent", null));
    assertEquals(ofOne, CountStatementHook.statementsOf(() -> list("").then().statusCode(200)));
    List<Long> walked = new ArrayList<>();
    List<Integer> sizes = new ArrayList<>();
    String after = "";
    while (after != null) {
      var page = list("?limit=20" + after).then().statusCode(200).extract().jsonPath();
      var items = page.getList("items.id", Long.class);
      sizes.add(items.size());
      walked.addAll(items);
      String next = page.getString("nextCursor");
      after = next == null ? null : "&after=" + next;
    }
    assertEquals(List.of(20, 20, 11), sizes);
    assertEquals(ids.reversed(), walked);
    assertEquals(50, list("").jsonPath().getList("items").size());
  }

  /** The contract names whatever the list can answer, and nothing else. */
  @Test
  void theKindsTheStatesAndTheReasonsInTheContractAreThoseOfTheRules() {
    given()
        .basePath("")
        .accept("application/json")
        .get("/q/openapi")
        .then()
        .statusCode(200)
        .body(
            ENUM.formatted("kind"),
            is(Arrays.stream(SmsRules.Kind.values()).map(Wire::wire).toList()))
        .body(
            ENUM.formatted("state"),
            is(List.of("waiting", "sent", "failed", "unknown", "not_sent")))
        .body(
            ENUM.formatted("reason"),
            is(Arrays.stream(SmsRules.Reason.values()).map(Wire::wire).toList()));
  }
}
