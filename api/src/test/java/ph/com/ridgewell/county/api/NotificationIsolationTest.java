package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.NotificationApi.count;
import static ph.com.ridgewell.county.api.NotificationApi.list;
import static ph.com.ridgewell.county.api.NotificationApi.read;

import io.agroal.api.AgroalDataSource;
import io.quarkus.mailer.MockMailbox;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.persistence.EmailRound;

/** Notifications across businesses, and for callers of none (plan PI19, A-I1 and A-Z1). */
@QuarkusTest
class NotificationIsolationTest {
  private static final java.time.Instant AT =
      TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject MockMailbox mailbox;
  @Inject EmailRound round;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(AT);
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, owner);
    }
  }

  private List<Long> placements(PaymentShop s, int count) throws SQLException {
    try (Connection c = source.getConnection()) {
      return NotificationFixtures.placements(c, s, count, AT);
    }
  }

  // A-I1, T1: an id is a place in a list, never whose list it is.
  @Test
  @TestSecurity(
      user = "notification-iso-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-iso-list")})
  void whatHappenedAtAnotherBusinessIsNotListedWhateverTheCursor() throws SQLException {
    var b = shop("notification-iso-list");
    var a = shop("notification-iso-list-" + UUID.randomUUID());
    long before = placements(a, 1).getFirst();
    long mine = placements(b, 1).getFirst();
    long theirs = placements(a, 2).getLast();
    list("").then().statusCode(200).body("items.id", contains((int) mine));
    list("?after=" + Cursors.NOTIFICATIONS.encode(new Paging.NotificationKey(theirs)))
        .then()
        .statusCode(200)
        .body("items.id", contains((int) mine));
    list("?after=" + Cursors.NOTIFICATIONS.encode(new Paging.NotificationKey(before + 1)))
        .then()
        .statusCode(200)
        .body("items", empty());
  }

  // A-I1, T1
  @Test
  @TestSecurity(
      user = "notification-iso-count",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-iso-count")})
  void whatHappenedAtAnotherBusinessIsNotCounted() throws SQLException {
    var b = shop("notification-iso-count");
    placements(shop("notification-iso-count-" + UUID.randomUUID()), 3);
    count().then().statusCode(200).body("unread", is(0));
    placements(b, 1);
    count().then().statusCode(200).body("unread", is(1));
  }

  // A-I1, T1: an id of another business's is only a number, and marks no further than one's own.
  @Test
  @TestSecurity(
      user = "notification-iso-read",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-iso-read")})
  void aMarkByAnIdOfAnotherBusinessReadsNothingOfItAndNoneToCome() throws SQLException {
    var b = shop("notification-iso-read");
    var a = shop("notification-iso-read-" + UUID.randomUUID());
    long mine = placements(b, 1).getFirst();
    long theirs = placements(a, 1).getFirst();
    read(theirs).then().statusCode(204);
    count().then().statusCode(200).body("unread", is(0));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(Map.of("tenant_id", b.tenant(), "user_id", b.owner(c), "read_to", mine)),
          TestSql.rows(
              c,
              "SELECT * FROM notification_read WHERE tenant_id IN (?,?)",
              a.tenant(),
              b.tenant()));
    }
    placements(b, 1);
    count().then().statusCode(200).body("unread", is(1));
  }

  // A-I1, T1: a removed staff member's mark outlives the membership, and says nothing of the next one.
  @Test
  @TestSecurity(
      user = "notification-iso-mark",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-iso-mark")})
  void aMarkMadeAtAnotherBusinessReadsNothingHere() throws SQLException {
    var b = shop("notification-iso-mark");
    var a = shop("notification-iso-mark-" + UUID.randomUUID());
    long mine = placements(b, 1).getFirst();
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "INSERT INTO notification_read(tenant_id,user_id,read_to) VALUES (?,?,?)",
          a.tenant(),
          b.owner(c),
          mine);
    }
    count().then().statusCode(200).body("unread", is(1));
    list("").then().statusCode(200).body("items.unread", contains(true));
  }

  // B-I1, T3: also of a business one works at now and a business one worked at before.
  @Test
  void whatHappensAtOneBusinessIsMailedToNobodyOfAnother() throws SQLException {
    EmailFixtures.nothingLeft(source);
    mailbox.clear();
    String owner = "owner-" + UUID.randomUUID() + "@example.test";
    try (Connection c = source.getConnection()) {
      var a = PaymentShop.make(c, "notification-iso-mail-" + UUID.randomUUID());
      var b = PaymentShop.make(c, "notification-iso-mail-" + UUID.randomUUID());
      long ownerOfA = EmailFixtures.owner(c, a, "a-" + UUID.randomUUID() + "@example.test", AT);
      long staffOfA = EmailFixtures.staff(c, a, "a-" + UUID.randomUUID() + "@example.test", AT);
      for (long user : List.of(ownerOfA, staffOfA))
        for (long tenant : List.of(a.tenant(), b.tenant()))
          NotificationFixtures.wantsEmail(c, tenant, user, AT);
      EmailFixtures.owner(c, b, owner, AT);
      NotificationFixtures.placements(c, b, 1, AT);

      assertEquals(0, round.run());

      assertEquals(1, mailbox.getMailsSentTo(owner).size());
      assertEquals(1, mailbox.getTotalMessagesSent());
      assertEquals(List.of(), EmailFixtures.deliveries(c, a.tenant()));
      assertEquals(
          List.of(b.tenant()),
          EmailFixtures.deliveries(c, b.tenant()).stream()
              .map(row -> row.get("tenant_id"))
              .toList());
    }
  }

  // B-I1, T11: who asks is who it is set for, whoever else the request names.
  @Test
  @TestSecurity(
      user = "notification-iso-switch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-iso-switch")})
  void theSwitchHasNoWayToNameAnotherMember() throws SQLException {
    var b = shop("notification-iso-switch");
    var a = shop("notification-iso-switch-" + UUID.randomUUID());
    long other;
    long owner;
    try (Connection c = source.getConnection()) {
      other = a.owner(c);
      owner = b.owner(c);
    }
    given()
        .basePath("")
        .contentType("application/json")
        .queryParam("userId", other)
        .queryParam("tenantId", a.tenant())
        .header("X-Tenant-Id", a.tenant())
        .body(
            "{\"email\":true,\"userId\":"
                + other
                + ",\"tenantId\":"
                + a.tenant()
                + ",\"address\":\"other@example.test\"}")
        .put("/api/notifications/settings")
        .then()
        .statusCode(200)
        .body("email", is(true))
        .body("size()", is(2));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(Map.of("tenant_id", b.tenant(), "user_id", owner)),
          TestSql.rows(
              c,
              "SELECT tenant_id, user_id FROM notification_setting WHERE tenant_id IN (?,?)",
              a.tenant(),
              b.tenant()));
      assertEquals(
          null, TestSql.one(c, "SELECT email FROM app_user WHERE id = ?", owner).get("email"));
    }
  }

  // A-Z1
  @Test
  void aLinkIsNoCredentialOnAnyOperationOfNotificationsAndNoneIsUnderIt() throws SQLException {
    var s = shop("notification-iso-link-" + UUID.randomUUID());
    placements(s, 1);
    var operations = NotificationApi.operations();
    for (String operation : operations) {
      String[] parts = operation.split(" ");
      String body = AccessTable.validBody(operation);
      given()
          .basePath("")
          .header("Authorization", "Bearer " + s.rosa().token())
          .contentType("application/json")
          .body(body)
          .request(parts[0], "/api/" + parts[1])
          .then()
          .statusCode(401);
      given()
          .basePath("")
          .contentType("application/json")
          .body(body)
          .request(parts[0], "/api/order/" + s.rosa().token() + "/" + parts[1])
          .then()
          .statusCode(404);
    }
    assertEquals(OPERATIONS, operations);
  }

  private static final List<String> OPERATIONS =
      List.of(
          "GET notifications",
          "GET notifications/count",
          "GET notifications/settings",
          "POST notifications/read",
          "PUT notifications/settings");
}
