package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.NotificationFixtures.told;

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
import ph.com.ridgewell.county.api.NotificationFixtures.Told;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.Sessions;

/** What the other side does that members are told of, once each (plan PI19, A-E1 to A-E6). */
@QuarkusTest
class NotificationEventApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(AT);
    payMongo.reset();
  }

  @AfterEach
  void releaseClock() {
    payMongo.reset();
    clock.release();
  }

  private PaymentShop shop(String name) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, "notification-" + name + "-" + UUID.randomUUID());
    }
  }

  /** Opens a second branch, and has Rosa order from it from now on; its id. */
  private long rosaInCebu(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      long cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.rosa().id(), cebu);
      return cebu;
    }
  }

  private long first(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return BranchFixtures.first(c, s.tenant());
    }
  }

  private long quote(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return NotificationFixtures.sentQuote(c, s, s.rosa().id(), 1);
    }
  }

  // A-E1
  @Test
  void anOrderPlacedFromALinkIsToldWithItsResellerAndBranch() throws SQLException {
    var s = shop("placed");
    long cebu = rosaInCebu(s);
    long order = NotificationApi.placed(s.rosa().token(), s.ham());
    assertEquals(
        List.of(new Told("order_placed", cebu, s.rosa().id(), order, null, AT)), told(source, s));
  }

  // A-E2: of the order's branch, wherever its reseller orders from by now.
  @Test
  void anOrderItsResellerCancelledIsTold() throws SQLException {
    var s = shop("cancelled");
    long main = first(s);
    rosaInCebu(s);
    PaymentApi.cancelByLink(s.rosa().token(), s.rosa().placed()).then().statusCode(200);
    assertEquals(
        List.of(new Told("order_cancelled", main, s.rosa().id(), s.rosa().placed(), null, AT)),
        told(source, s));
  }

  // A-E3: one event, not an acceptance and a placement.
  @Test
  void anAcceptedQuoteIsToldOnceWithTheOrderItPlaced() throws SQLException {
    var s = shop("accepted");
    long cebu = rosaInCebu(s);
    long quote = quote(s);
    long order =
        NotificationApi.accept(s.rosa().token(), quote, UUID.randomUUID())
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    assertEquals(
        List.of(new Told("quote_accepted", cebu, s.rosa().id(), order, quote, AT)),
        told(source, s));
  }

  // A-E4: it has no order, so the branch is the one that would have delivered it.
  @Test
  void aDeclinedQuoteIsTold() throws SQLException {
    var s = shop("declined");
    long cebu = rosaInCebu(s);
    long quote = quote(s);
    NotificationApi.decline(s.rosa().token(), quote).then().statusCode(200);
    assertEquals(
        List.of(new Told("quote_declined", cebu, s.rosa().id(), null, quote, AT)),
        told(source, s));
  }

  // A-E5
  @Test
  void aResellersReportOfADeliveryIsTold() throws SQLException {
    var s = shop("reported");
    long main = first(s);
    rosaInCebu(s);
    DiscrepancyFixtures.fileAsReseller(
            s.rosa().token(),
            s.rosa().thousand(),
            DiscrepancyFixtures.body(DiscrepancyFixtures.line(s.ham(), "8")))
        .then()
        .statusCode(201);
    assertEquals(
        List.of(new Told("discrepancy_reported", main, s.rosa().id(), s.rosa().thousand(), null, AT)),
        told(source, s));
  }

  // A-E6: PayMongo's event and a check find the same money, and it is told once.
  @Test
  @TestSecurity(
      user = "notification-paid",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-paid")})
  void moneyThatCameOnlineIsToldOnceWhoeverFoundIt() throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "notification-paid");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.liveKey('n')).then().statusCode(200);
    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    OnlineApi.paidAt(rosa.token(), rosa.fiveHundred());
    var byEvent = OnlineEventApi.opened(source, payMongo, rosa.thousand());
    var byCheck = OnlineEventApi.opened(source, payMongo, rosa.fiveHundred());

    byEvent.paid(AT, 100_000).then().statusCode(200);
    byEvent.paid(AT, 100_000).then().statusCode(200);
    payMongo.has(
        byCheck.session(), "\"active\"", Sessions.paid(byCheck.session(), 50_000));
    Instant later = AT.plusSeconds(60);
    clock.pin(later);
    OnlineApi.checkAsMember(rosa.fiveHundred()).then().statusCode(200);
    byCheck.paid(later, 50_000).then().statusCode(200);

    assertEquals(
        List.of(
            new Told("paid_online", first(s), rosa.id(), rosa.thousand(), null, AT),
            new Told("paid_online", first(s), rosa.id(), rosa.fiveHundred(), null, later)),
        told(source, s));
  }
}
