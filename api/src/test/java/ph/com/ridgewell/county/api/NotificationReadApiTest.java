package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.NotificationApi.count;
import static ph.com.ridgewell.county.api.NotificationApi.list;
import static ph.com.ridgewell.county.api.NotificationApi.read;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A member's own mark of what they have read (plan PI19, A-K1). */
@QuarkusTest
class NotificationReadApiTest {
  @Inject AgroalDataSource source;

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, owner);
    }
  }

  private List<Long> placements(PaymentShop s, int count) throws SQLException {
    try (Connection c = source.getConnection()) {
      return NotificationFixtures.placements(c, s, count, java.time.Instant.now());
    }
  }

  private List<Map<String, Object>> marks(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
          c,
          "SELECT user_id, read_to FROM notification_read WHERE tenant_id = ? ORDER BY user_id",
          s.tenant());
    }
  }

  @Test
  @TestSecurity(
      user = "notification-read",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-read")})
  void aMarkReadsEverythingUpToItAndNeverGoesBack() throws SQLException {
    var s = shop("notification-read");
    var ids = placements(s, 3);
    read(ids.get(1)).then().statusCode(204).header("Cache-Control", "no-store").body(emptyString());
    list("").then().statusCode(200).body("items.unread", contains(true, false, false));
    count().then().statusCode(200).body("unread", is(1));

    read(ids.get(0)).then().statusCode(204);
    count().then().statusCode(200).body("unread", is(1));
    read(ids.get(1)).then().statusCode(204);
    list("").then().statusCode(200).body("items.unread", contains(true, false, false));

    read(ids.get(2)).then().statusCode(204);
    count().then().statusCode(200).body("unread", is(0));
  }

  @Test
  @TestSecurity(
      user = "notification-read-ahead",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-read-ahead")})
  void aMarkAheadOfWhatHappenedReadsOnlyThat() throws SQLException {
    var s = shop("notification-read-ahead");
    read(Long.MAX_VALUE).then().statusCode(204);
    placements(s, 2);
    count().then().statusCode(200).body("unread", is(2));
    read(Long.MAX_VALUE).then().statusCode(204);
    count().then().statusCode(200).body("unread", is(0));
    placements(s, 1);
    count().then().statusCode(200).body("unread", is(1));
  }

  // T1, within one business: whose mark it is comes from who is signed in.
  @Test
  @TestSecurity(
      user = "notification-read-own",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-read-own")})
  void aMarkIsOfTheMemberWhoMadeItAlone() throws SQLException {
    var s = shop("notification-read-own");
    var ids = placements(s, 2);
    long me;
    long other;
    try (Connection c = source.getConnection()) {
      me = s.owner(c);
      other = TestOwners.addStaff(c, s.tenant(), "notification-read-own-other");
      TestSql.execute(
          c,
          "INSERT INTO notification_read(tenant_id,user_id,read_to) VALUES (?,?,?)",
          s.tenant(),
          other,
          ids.get(0));
    }
    count().then().statusCode(200).body("unread", is(2));
    read(ids.get(1)).then().statusCode(204);
    assertEquals(
        List.of(
            Map.of("user_id", me, "read_to", ids.get(1)),
            Map.of("user_id", other, "read_to", ids.get(0))),
        marks(s));
  }
}
