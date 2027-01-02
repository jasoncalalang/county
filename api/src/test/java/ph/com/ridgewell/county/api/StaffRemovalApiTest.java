package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Invitations;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/**
 * Removing a staff member also withdraws the invitations of the business still open for the address
 * county last saw for them, so an invitation sent after they joined cannot bring them back (ADR
 * 0022, Decision 3). The owner acts over HTTP; the removed person, a second identity, acts through
 * the service, because one test method holds one signed-in identity.
 */
@QuarkusTest
class StaffRemovalApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject Invitations invitations;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static Requests.TokenEmail token(String email, String name) {
    return new Requests.TokenEmail(email, Boolean.TRUE, null, name);
  }

  private long business(String ownerSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, ownerSubject);
    }
  }

  /** A staff member whose user has the address county last saw for them (null: none known). */
  private long member(long tenant, String subject, String address) throws SQLException {
    try (Connection c = source.getConnection()) {
      long user = TestOwners.addStaff(c, tenant, subject);
      TestSql.execute(c, "UPDATE app_user SET email = ? WHERE id = ?", address, user);
      return TestSql.id(
          TestSql.one(
              c, "SELECT id FROM staff_member WHERE tenant_id = ? AND user_id = ?", tenant, user));
    }
  }

  private long invitation(long tenant, String address) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.inviteForAWeek(c, tenant, address);
    }
  }

  private long count(String sql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ((Number) TestSql.one(c, sql, args).get("n")).longValue();
    }
  }

  private long invitationRows(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.invitations(c, tenant);
    }
  }

  private static void remove(long row) {
    given().basePath("").delete("/api/staff/" + row).then().statusCode(204);
  }

  private static long invite(String address) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"email\":\"" + address + "\"}")
        .post("/api/staff/invitations")
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getLong("id");
  }

  @Test
  @TestSecurity(
      user = "rejoin-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "rejoin-owner")})
  void aRemovedMemberCannotRejoinThroughAnInvitationSentAfterTheyJoined() throws SQLException {
    long tenant = business("rejoin-owner");
    var a = token("Ramon.Cruz@Gmail.com", "Ramon Cruz");
    long first = invite("ramon.cruz@gmail.com");
    invitations.accept("rejoin-a", a, first);
    long second = invite("ramon.cruz@gmail.com");
    assertNotEquals(first, second);
    assertEquals(1, invitations.open(a).size());
    long row =
        given().basePath("").get("/api/staff").then().extract().jsonPath().getLong("staff[0].id");

    remove(row);

    given().basePath("").get("/api/staff").then().body("staff", hasSize(0)).body("invitations", hasSize(0));
    assertEquals(0, invitationRows(tenant));
    assertEquals(0, invitations.open(a).size());
    var refused = assertThrows(Refusal.class, () -> invitations.accept("rejoin-a", a, second));
    var unknown = assertThrows(Refusal.class, () -> invitations.accept("rejoin-a", a, Long.MAX_VALUE));
    assertEquals(Refusal.Kind.NOT_FOUND, refused.kind());
    assertEquals(unknown.kind(), refused.kind());
    assertEquals(unknown.getMessage(), refused.getMessage());
    assertEquals(0, count("SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant));
  }

  @Test
  @TestSecurity(
      user = "remove-isolated",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "remove-isolated")})
  void anotherBusinessesInvitationToTheSameAddressIsLeftOpen() throws SQLException {
    long tenant = business("remove-isolated");
    long other = business("remove-isolated-other-owner");
    long row = member(tenant, "remove-isolated-member", "shared.person@gmail.com");
    long here = invitation(tenant, "shared.person@gmail.com");
    long there = invitation(other, "shared.person@gmail.com");

    remove(row);

    assertEquals(0, count("SELECT count(*) AS n FROM staff_invitation WHERE id = ?", here));
    assertEquals(1, count("SELECT count(*) AS n FROM staff_invitation WHERE id = ?", there));
    assertEquals(1, invitationRows(other));
  }

  @Test
  @TestSecurity(
      user = "remove-other-address",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "remove-other-address")})
  void anInvitationOfThisBusinessToAnotherAddressIsLeftOpen() throws SQLException {
    long tenant = business("remove-other-address");
    long row = member(tenant, "remove-other-address-member", "first.address@gmail.com");
    long first = invitation(tenant, "first.address@gmail.com");
    long second = invitation(tenant, "second.address@gmail.com");

    remove(row);

    assertEquals(0, count("SELECT count(*) AS n FROM staff_invitation WHERE id = ?", first));
    assertEquals(1, count("SELECT count(*) AS n FROM staff_invitation WHERE id = ?", second));
  }

  @Test
  @TestSecurity(
      user = "remove-no-address",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "remove-no-address")})
  void aMemberWithNoKnownAddressIsRemovedWithoutErrorAndNoInvitationGoes() throws SQLException {
    long tenant = business("remove-no-address");
    long row = member(tenant, "remove-no-address-member", null);
    invitation(tenant, "somebody@gmail.com");

    remove(row);

    assertEquals(0, count("SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant));
    assertEquals(1, invitationRows(tenant));
  }

  @Test
  @TestSecurity(
      user = "remove-case",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "remove-case")})
  void theAddressCountySawIsCanonicalisedLikeAnInvitationBeforeItIsCompared() throws SQLException {
    long tenant = business("remove-case");
    long row = member(tenant, "remove-case-member", "  Ana.Reyes+Shop@GMAIL.com ");
    long id = invitation(tenant, "ana.reyes+shop@gmail.com");

    remove(row);

    assertEquals(0, count("SELECT count(*) AS n FROM staff_invitation WHERE id = ?", id));
  }

  @Test
  @TestSecurity(
      user = "remove-lookalike",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "remove-lookalike")})
  void anAddressThatIsNotPlainAsciiMatchesNoInvitation() throws SQLException {
    long tenant = business("remove-lookalike");
    // The Kelvin sign folds to "k" under a database lower(); a plain ASCII invitation must stay.
    long row = member(tenant, "remove-lookalike-member", "Kim@gmail.com");
    long id = invitation(tenant, "kim@gmail.com");

    remove(row);

    assertEquals(1, count("SELECT count(*) AS n FROM staff_invitation WHERE id = ?", id));
  }

  // Plan PI11, Z2
  @Test
  @TestSecurity(
      user = "removed-stock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "removed-stock")})
  void aRemovedMemberIsNotFoundOnEveryStockOperation() throws SQLException {
    StockShop shop;
    try (Connection c = source.getConnection()) {
      shop = StockShop.make(c, "removed-stock-owner");
      TestOwners.addStaff(c, shop.tenant(), "removed-stock");
      StockShop.track(c, shop.small(), "5");
    }
    StockApi.list("").then().statusCode(200);
    List<Object> before;
    long branch;
    try (Connection c = source.getConnection()) {
      branch = BranchFixtures.first(c, shop.tenant());
      assertEquals(
          1, TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", shop.tenant()));
      before = shop.stored(c);
    }
    // The lots have their own walk, in StaffAccessApiTest.
    var operations =
        AccessTable.LEVELS.keySet().stream()
            .filter(o -> o.contains("stock") && !o.contains("/lots") && !o.contains("/sorts"))
            .toList();
    assertEquals(11, operations.size());
    for (String operation : operations) {
      String[] parts = operation.split(" ");
      given()
          .basePath("")
          .contentType("application/json")
          .body(
              AccessTable.validBody(operation)
                  .replace("\"branchId\":1,", "\"branchId\":" + branch + ",")
                  .replace("\"variantId\":1,", "\"variantId\":" + shop.small() + ","))
          .request(
              parts[0],
              "/api/"
                  + parts[1]
                      .replace("{id}", String.valueOf(shop.tocino()))
                      .replace("{variantId}", String.valueOf(shop.small())))
          .then()
          .statusCode(404)
          .body("detail", is("Not found"));
    }
    try (Connection c = source.getConnection()) {
      assertEquals(before, shop.stored(c));
    }
  }

  // Plan PI16, A-Z2 and C-I1
  @Test
  @TestSecurity(
      user = "removed-payments",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "removed-payments")})
  void aRemovedMemberIsNotFoundOnEveryPaymentOperation() throws SQLException {
    PaymentShop shop;
    try (Connection c = source.getConnection()) {
      shop = PaymentShop.make(c, "removed-payments-owner");
      TestOwners.addStaff(c, shop.tenant(), "removed-payments");
    }
    clock.pin(TestClock.manila(PaymentShop.TODAY + "T15:00:00"));
    long rosa = shop.rosa().id();
    long payment = PaymentApi.recorded(rosa, "100");
    PaymentApi.page(rosa, "").then().statusCode(200);
    PaymentApi.receivable(rosa).then().statusCode(200);
    PaymentApi.credit(shop.rosa().threeHundred()).then().statusCode(201);
    PaymentApi.recorded(rosa, "100");
    List<Object> before;
    try (Connection c = source.getConnection()) {
      assertEquals(
          1, TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", shop.tenant()));
      before = PaymentApi.stored(c, shop.tenant());
    }
    var refused =
        List.of(
            PaymentApi.record(rosa, PaymentApi.payment("100")),
            PaymentApi.page(rosa, ""),
            PaymentApi.receivable(rosa),
            PaymentApi.voided(payment, "\"Typed twice\""),
            PaymentApi.credit(shop.rosa().threeHundred()));
    assertEquals(PaymentApi.operations().size(), refused.size());
    for (var answer : refused)
      answer.then().statusCode(404).body("detail", is("Not found"));
    try (Connection c = source.getConnection()) {
      assertEquals(before, PaymentApi.stored(c, shop.tenant()));
    }
  }

  // Plan PI17, A-Z1, T3
  @Test
  @TestSecurity(
      user = "removed-online",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "removed-online")})
  void aRemovedMemberIsNotFoundOnThePayMongoAccountNorOnWhatIsAskedOfIt() throws SQLException {
    PaymentShop shop;
    try (Connection c = source.getConnection()) {
      shop = PaymentShop.make(c, "removed-online-owner");
    }
    long tenant = shop.tenant();
    member(tenant, "removed-online", null);
    OnlineApi.status().then().statusCode(403);
    OnlineApi.checkAsMember(shop.rosa().thousand()).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(1, TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", tenant));
    }
    for (var answer :
        List.of(
            OnlineApi.status(),
            OnlineApi.connect(OnlineApi.testKey('r')),
            OnlineApi.disconnect(),
            OnlineApi.checkAsMember(shop.rosa().thousand())))
      answer.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(
        0, count("SELECT count(*) AS n FROM payment_connection WHERE tenant_id = ?", tenant));
  }

  // Plan PI19, C-Z1, T12
  @Test
  @TestSecurity(
      user = "removed-sms",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "removed-sms")})
  void aRemovedMemberIsNotFoundOnTheTextsAndTheSemaphoreAccount() throws SQLException {
    PaymentShop shop;
    try (Connection c = source.getConnection()) {
      shop = PaymentShop.make(c, "removed-sms-owner");
    }
    long tenant = shop.tenant();
    member(tenant, "removed-sms", null);
    SmsApi.status().then().statusCode(403);
    try (Connection c = source.getConnection()) {
      assertEquals(1, TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", tenant));
    }
    for (var answer :
        List.of(
            SmsApi.status(),
            SmsApi.connect(FakeSemaphore.key('r')),
            SmsApi.disconnect(),
            SmsApi.list(""),
            SmsApi.start(shop.rosa().id()),
            SmsApi.stop(shop.rosa().id())))
      answer.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(0, count("SELECT count(*) AS n FROM sms_connection WHERE tenant_id = ?", tenant));
  }
}
