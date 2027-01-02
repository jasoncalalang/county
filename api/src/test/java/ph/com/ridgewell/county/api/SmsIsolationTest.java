package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.persistence.ResellerTexts;
import ph.com.ridgewell.county.persistence.SmsConnections;
import ph.com.ridgewell.county.persistence.SmsRound;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** A business's texts and who is not of it (plan PI19, C-I1, T2). */
@QuarkusTest
class SmsIsolationTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;
  @Inject ResellerTexts texts;
  @Inject SmsConnections connections;
  @Inject SmsRound round;
  @Inject TestClock clock;

  @BeforeEach
  void forgetCalls() {
    semaphore.reset();
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** What a business has of texts, and its audit log. */
  private List<Object> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return List.of(
          SmsFixtures.connections(c, tenant),
          SmsFixtures.messages(c, tenant),
          AuditRows.entries(c, tenant));
    }
  }

  // C-Z1
  @Test
  void theConnectionAndTheListRefuseNoCredentialAndALinkTokenAndAreNotUnderTheLink() throws SQLException {
    String token;
    try (Connection c = source.getConnection()) {
      token = PaymentShop.make(c, "sms-link-" + UUID.randomUUID()).rosa().token();
    }
    var operations =
        AccessTable.LEVELS.keySet().stream()
            .filter(o -> o.matches("[A-Z]+ (" + SmsApi.PATH + "|" + SmsApi.MESSAGES + ")"))
            .toList();
    assertEquals(4, operations.size());
    for (String operation : operations) {
      String verb = operation.split(" ")[0];
      String path = operation.split(" ")[1];
      for (String bearer : List.of("", "Bearer " + token)) {
        var request =
            given()
                .basePath("")
                .contentType("application/json")
                .body(AccessTable.validBody(operation));
        if (!bearer.isEmpty()) request.header("Authorization", bearer);
        request.request(verb, "/api/" + path).then().statusCode(401);
      }
      given()
          .basePath("")
          .contentType("application/json")
          .body(AccessTable.validBody(operation))
          .request(verb, "/api/order/" + token + "/" + path)
          .then()
          .statusCode(404);
    }
  }

  // C-I1
  @Test
  @TestSecurity(
      user = "sms-tenant-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-tenant-b")})
  void anotherBusinessConnectsReplacesAndDisconnectsWithoutSeeingOrTouchingThisOne() throws SQLException {
    long a;
    try (Connection c = source.getConnection()) {
      a = TestOwners.createBusiness(c, "sms-tenant-a");
      TestOwners.createBusiness(c, "sms-tenant-b");
    }
    var ofA = connections.connect("sms-tenant-a", new Secret(key('a')), "AAAA");
    assertEquals("AAAA", ofA.senderName());
    var before = stored(a);

    SmsApi.status().then().statusCode(200).body("connected", is(false));
    // A's own key too: one business says nothing of what another has.
    for (char letter : new char[] {'b', 'a'}) {
      SmsApi.connect(key(letter), "BBBB").then().statusCode(200).body("senderName", is("BBBB"));
      assertEquals(before, stored(a));
      assertEquals(ofA, connections.status("sms-tenant-a"));
    }
    SmsApi.disconnect().then().statusCode(200).body("connected", is(false));
    assertEquals(before, stored(a));
    assertEquals(ofA, connections.status("sms-tenant-a"));
  }

  // C-I1, T2
  @Test
  @TestSecurity(
      user = "sms-switch-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-switch-b")})
  void aResellerOfAnotherBusinessIsNotFoundAndStaysAsTheyAre() throws SQLException {
    PaymentShop a;
    PaymentShop b;
    try (Connection c = source.getConnection()) {
      a = PaymentShop.make(c, "sms-switch-a");
      b = PaymentShop.make(c, "sms-switch-b");
    }
    texts.start("sms-switch-a", a.rosa().id());
    SmsApi.start(b.rosa().id()).then().statusCode(200);
    var before = List.of(resellers(a), stored(a.tenant()));
    SmsApi.stop(a.rosa().id()).then().statusCode(404).body("detail", is("Not found"));
    SmsApi.start(a.ben().id()).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, List.of(resellers(a), stored(a.tenant())));
  }

  // C-I1, T2: an id is a place in a list, never whose list it is.
  @Test
  @TestSecurity(
      user = "sms-list-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-list-b")})
  void theTextsOfAnotherBusinessAreNotListedWhateverTheCursor() throws SQLException {
    long before;
    long mine;
    long theirs;
    try (Connection c = source.getConnection()) {
      var a = PaymentShop.make(c, "sms-list-a");
      var b = PaymentShop.make(c, "sms-list-b");
      before = SmsFixtures.waiting(c, a, a.rosa(), "confirmed", AT);
      mine = SmsFixtures.waiting(c, b, b.rosa(), "confirmed", AT);
      theirs = SmsFixtures.waiting(c, a, a.rosa(), "cancelled", AT);
    }
    SmsApi.list("").then().statusCode(200).body("items.id", contains((int) mine));
    SmsApi.list("?after=" + Cursors.SMS.encode(new Paging.SmsKey(theirs)))
        .then()
        .statusCode(200)
        .body("items.id", contains((int) mine));
    SmsApi.list("?after=" + Cursors.SMS.encode(new Paging.SmsKey(before + 1)))
        .then()
        .statusCode(200)
        .body("items", empty());
  }

  // C-I1, T3
  @Test
  @TestSecurity(
      user = "sms-event-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-event-b")})
  void whatOneBusinessDoesTextsItsOwnResellerWithItsOwnAccountAndNobodyOfAnother()
      throws SQLException {
    PaymentShop a;
    PaymentShop b;
    SmsFixtures.nothingLeft(source);
    clock.pin(AT);
    try (Connection c = source.getConnection()) {
      a = PaymentShop.make(c, "sms-event-a");
      b = PaymentShop.make(c, "sms-event-b");
      TestSql.execute(
          c, "UPDATE reseller SET mobile = '+639181234567' WHERE id = ?", b.rosa().id());
    }
    connections.connect("sms-event-a", new Secret(key('a')), "AAAA");
    connections.connect("sms-event-b", new Secret(key('b')), "BBBB");
    texts.start("sms-event-a", a.rosa().id());
    texts.start("sms-event-b", b.rosa().id());
    var before = stored(a.tenant());
    semaphore.reset();
    PaymentApi.confirm(b.rosa().placed()).then().statusCode(200);
    assertEquals(0, round.run());
    assertEquals(
        List.of(key('b') + " 639181234567 BBBB"),
        semaphore.texts().stream()
            .map(call -> call.form().get("apikey") + " " + call.form().get("number") + " "
                + call.form().get("sendername"))
            .toList());
    assertEquals(before, stored(a.tenant()));
    SmsApi.list("")
        .then()
        .statusCode(200)
        .body("items.resellerId", contains((int) b.rosa().id()))
        .body("items.state", contains("sent"));
  }

  private Object resellers(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
          c,
          "SELECT to_jsonb(r)::text AS row FROM reseller r WHERE tenant_id = ? ORDER BY id",
          s.tenant());
    }
  }
}
