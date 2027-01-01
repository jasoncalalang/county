package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.is;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;

/** Pay when no session can be made (plan PI17, B-P2a to B-P2f). */
@QuarkusTest
class OnlineCheckoutFailureTest {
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
  void release() {
    payMongo.reset();
    clock.release();
  }

  private PaymentShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, subject);
    }
  }

  /** The same, connected with a test key, and nothing called since. */
  private PaymentShop connected(String subject) throws SQLException {
    var s = shop(subject);
    OnlineApi.connect(OnlineApi.testKey('p')).then().statusCode(200);
    payMongo.reset();
    return s;
  }

  private void sql(String sql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, sql, args);
    }
  }

  private List<Map<String, Object>> sessions(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.sessions(c, order);
    }
  }

  private static void refused(int status, String says, Response answer) {
    answer
        .then()
        .statusCode(status)
        .contentType("application/problem+json")
        .body("detail", is(says))
        .body("errors", aMapWithSize(0));
  }

  // B-P2a
  @Test
  @TestSecurity(
      user = "online-pay-not",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-not")})
  void anOrderThatIsNotOfferedIsRefusedAndNobodyIsCalled() throws SQLException {
    var s = connected("online-pay-not");
    var rosa = s.rosa();
    PaymentApi.cancel(rosa.placed()).then().statusCode(200);
    sql("UPDATE sales_order SET paid = true, paid_at = now() WHERE id = ?", rosa.threeHundred());
    PaymentApi.recorded(rosa.id(), "500", PaymentApi.line(rosa.fiveHundred(), "500"));
    PaymentApi.recorded(rosa.id(), "999.01", PaymentApi.line(rosa.thousand(), "999.01"));
    for (long order :
        List.of(rosa.placed(), rosa.threeHundred(), rosa.fiveHundred(), rosa.thousand())) {
      refused(409, "This order cannot be paid online", OnlineApi.pay(rosa.token(), order));
      assertEquals(List.of(), sessions(order));
    }
    assertEquals(List.of(), payMongo.calls());
  }

  // B-P2a
  @Test
  @TestSecurity(
      user = "online-pay-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-none")})
  void withoutAConnectionThatOpensPayIsRefusedAndNobodyIsCalled() throws SQLException {
    var s = shop("online-pay-none");
    var rosa = s.rosa();
    String says = "Online payment is not available";
    refused(409, says, OnlineApi.pay(rosa.token(), rosa.thousand()));
    OnlineApi.connect(OnlineApi.testKey('p')).then().statusCode(200);
    payMongo.reset();
    sql("UPDATE payment_connection SET webhook_sealed = key_sealed WHERE tenant_id = ?", s.tenant());
    refused(409, says, OnlineApi.pay(rosa.token(), rosa.thousand()));
    OnlineApi.disconnect().then().statusCode(200);
    refused(409, says, OnlineApi.pay(rosa.token(), rosa.thousand()));
    assertEquals(List.of(), sessions(rosa.thousand()));
    assertEquals(List.of(), payMongo.calls());
  }
}
