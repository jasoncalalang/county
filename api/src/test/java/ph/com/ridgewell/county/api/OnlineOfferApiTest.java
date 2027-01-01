package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;

/** What a reseller's link says can be paid online of an order (plan PI17, B-O1). */
@QuarkusTest
class OnlineOfferApiTest {
  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(TestClock.manila(PaymentShop.TODAY + "T10:00:00"));
    payMongo.reset();
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private PaymentShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, subject);
    }
  }

  private void sql(String sql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, sql, args);
    }
  }

  /** The whole answer, so that no field more than the four goes unseen (T18). */
  private static String offer(PaymentShop s, long order) {
    return OnlineApi.offer(s.rosa().token(), order).then().statusCode(200).extract().asString();
  }

  @Test
  @TestSecurity(
      user = "online-offer",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-offer")})
  void anOrderThatIsPlacedConfirmedOrDeliveredIsOfferedForWhatItOwes() throws SQLException {
    var s = shop("online-offer");
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('o')).then().statusCode(200);
    assertEquals(OnlineApi.offered("1000.00", true, false), offer(s, rosa.thousand()));
    assertEquals(OnlineApi.offered("200.00", true, false), offer(s, rosa.placed()));
    PaymentApi.confirm(rosa.placed()).then().statusCode(200);
    assertEquals(OnlineApi.offered("200.00", true, false), offer(s, rosa.placed()));

    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    assertEquals(OnlineApi.offered("600.00", true, false), offer(s, rosa.thousand()));
    PaymentApi.recorded(rosa.id(), "599", PaymentApi.line(rosa.thousand(), "599"));
    assertEquals(OnlineApi.offered("1.00", true, false), offer(s, rosa.thousand()));

    OnlineApi.connect(OnlineApi.liveKey('o')).then().statusCode(200);
    assertEquals(OnlineApi.offered("200.00", false, false), offer(s, rosa.placed()));
  }

  @Test
  @TestSecurity(
      user = "online-offer-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-offer-none")})
  void nothingIsOfferedWithoutAConnectionThatOpens() throws SQLException {
    var s = shop("online-offer-none");
    String none = OnlineApi.notOffered(false);
    assertEquals(none, offer(s, s.rosa().thousand()));
    OnlineApi.connect(OnlineApi.testKey('o')).then().statusCode(200);
    for (String swapped : new String[] {"key_sealed = webhook_sealed", "webhook_sealed = key_sealed"}) {
      assertEquals(OnlineApi.offered("1000.00", true, false), offer(s, s.rosa().thousand()));
      sql(
          "UPDATE payment_connection SET " + swapped + " WHERE tenant_id = ? AND ended_at IS NULL",
          s.tenant());
      assertEquals(none, offer(s, s.rosa().thousand()), swapped);
      OnlineApi.connect(OnlineApi.testKey('o')).then().statusCode(200);
    }
    OnlineApi.disconnect().then().statusCode(200);
    assertEquals(none, offer(s, s.rosa().thousand()));
  }

  @Test
  @TestSecurity(
      user = "online-offer-over",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-offer-over")})
  void anOrderThatTakesNoMoneyOrOwesUnderAPesoIsNotOffered() throws SQLException {
    var s = shop("online-offer-over");
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('o')).then().statusCode(200);
    String none = OnlineApi.notOffered(false);

    PaymentApi.cancel(rosa.placed()).then().statusCode(200);
    assertEquals(none, offer(s, rosa.placed()), "cancelled");
    sql("UPDATE sales_order SET paid = true, paid_at = now() WHERE id = ?", rosa.threeHundred());
    assertEquals(none, offer(s, rosa.threeHundred()), "marked");
    PaymentApi.recorded(rosa.id(), "500", PaymentApi.line(rosa.fiveHundred(), "500"));
    assertEquals(none, offer(s, rosa.fiveHundred()), "paid");
    PaymentApi.recorded(rosa.id(), "999.01", PaymentApi.line(rosa.thousand(), "999.01"));
    assertEquals(none, offer(s, rosa.thousand()), "0.99 owed");
  }

  /** Also of an order that takes no more money: the page then still asks for the check (B-C3). */
  @Test
  @TestSecurity(
      user = "online-offer-waiting",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-offer-waiting")})
  void anOrderWithAnOpenSessionIsWaitedForAndOneWhoseSessionsAreOverIsNot() throws SQLException {
    var s = shop("online-offer-waiting");
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('o')).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      OnlineFixtures.session(c, s, rosa.thousand(), "1000", "open");
      OnlineFixtures.session(c, s, rosa.placed(), "200", "open");
      OnlineFixtures.session(c, s, rosa.fiveHundred(), "500", "creating");
      OnlineFixtures.session(c, s, rosa.threeHundred(), "300", "expired");
    }
    assertEquals(OnlineApi.offered("1000.00", true, true), offer(s, rosa.thousand()));
    PaymentApi.cancel(rosa.placed()).then().statusCode(200);
    assertEquals(OnlineApi.notOffered(true), offer(s, rosa.placed()));
    assertEquals(OnlineApi.offered("500.00", true, false), offer(s, rosa.fiveHundred()));
    assertEquals(OnlineApi.offered("300.00", true, false), offer(s, rosa.threeHundred()));
  }

  // B-X1, T18: an order with a payment that came online and another that is awaited.
  @Test
  @TestSecurity(
      user = "online-offer-keys",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-offer-keys")})
  void anOrderReadByTheLinkSaysNothingOfItsOnlinePayments() throws SQLException {
    var rosa = shop("online-offer-keys").rosa();
    OnlineApi.connect(OnlineApi.liveKey('o')).then().statusCode(200);
    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    OnlineEventApi.opened(source, payMongo, rosa.thousand())
        .paid(TestClock.manila(PaymentShop.TODAY + "T10:00:00"), 40_000)
        .then()
        .statusCode(200);
    OnlineApi.paidAt(rosa.token(), rosa.thousand());

    for (long order : List.of(rosa.thousand(), rosa.fiveHundred()))
      assertEquals(
          Set.of(
              "id",
              "resellerId",
              "resellerName",
              "number",
              "placedAt",
              "deliveryDate",
              "status",
              "total",
              "note",
              "paid",
              "confirmedAt",
              "deliveredAt",
              "cancelledAt",
              "paidAt",
              "lines",
              "events"),
          given()
              .basePath("")
              .get("/api/order/" + rosa.token() + "/orders/" + order)
              .then()
              .statusCode(200)
              .extract()
              .jsonPath()
              .getMap("$")
              .keySet());
  }
}
