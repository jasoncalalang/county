package ph.com.ridgewell.county.api;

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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.CapturedLog;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.Sessions;
import ph.com.ridgewell.county.paymongo.Signed;
import ph.com.ridgewell.county.persistence.OnlineConnections;
import ph.com.ridgewell.county.persistence.OnlineLog;

/** What reaches county's endpoint and writes no payment (plan PI17, B-W2). */
@QuarkusTest
class OnlineWebhookRefusalApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject OnlineConnections connections;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(AT);
    payMongo.reset();
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A business with a live account and a session of Rosa's order of 1,000.00 that is open. */
  private PaymentShop shop(String subject, char key) throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, subject);
    }
    connections.connect(subject, new Secret(OnlineApi.liveKey(key)));
    OnlineApi.paidAt(s.rosa().token(), s.rosa().thousand());
    return s;
  }

  private OnlineEventApi.Opened opened(PaymentShop s) throws SQLException {
    return OnlineEventApi.opened(source, payMongo, s.rosa().thousand());
  }

  /** What the businesses have of payments, sessions, connections and audit entries. */
  private List<Object> stored(PaymentShop... shops) throws SQLException {
    List<Object> stored = new ArrayList<>();
    try (Connection c = source.getConnection()) {
      for (var s : shops) {
        stored.add(PaymentApi.stored(c, s.tenant()));
        stored.add(OnlineFixtures.sessions(c, s.rosa().thousand()));
        stored.add(OnlineFixtures.connections(c, s.tenant()));
        stored.add(AuditRows.entries(c, s.tenant()));
      }
    }
    return stored;
  }

  /** The id of the order's session, and that of its connection, as county has them. */
  private long id(PaymentShop s, String column) throws SQLException {
    try (Connection c = source.getConnection()) {
      var session = OnlineFixtures.sessions(c, s.rosa().thousand()).getLast();
      return ((Number) session.get(column)).longValue();
    }
  }

  /** Each of these is answered so and logs so, and none writes anything. */
  private void eachIs(
      int status, List<String> logs, Map<String, Supplier<Response>> sent, PaymentShop... shops)
      throws SQLException {
    var before = stored(shops);
    Map<String, String> wrong = new LinkedHashMap<>();
    for (var each : sent.entrySet())
      try (var log = new CapturedLog(OnlineLog.class)) {
        int came = each.getValue().get().statusCode();
        if (came != status) wrong.put(each.getKey(), "" + came);
        else if (!logs.equals(log.lines())) wrong.put(each.getKey(), "logged " + log.lines());
      }
    assertEquals(Map.of(), wrong);
    assertEquals(before, stored(shops));
  }

  // T4, and the first of T5
  @Test
  void whatNoKnownEndpointSignedIsNotFoundAndLeavesNoTrace() throws SQLException {
    var s = shop("online-forged", 'f');
    var other = shop("online-forged-by", 'g');
    var session = opened(s);
    var theirs = opened(other);
    String body = Sessions.envelope(Sessions.PAID, session.pays(100_000));
    String good = Signed.header(session.secret(), Mode.LIVE, AT, body);
    String t = "" + AT.getEpochSecond();

    Map<String, Supplier<Response>> sent = new LinkedHashMap<>();
    sent.put("an unknown hook", () -> OnlineEventApi.send("A".repeat(22), good, body));
    sent.put("a malformed hook", () -> OnlineEventApi.send("x", good, body));
    sent.put(
        "a long hook", () -> OnlineEventApi.send("A".repeat(300), good, body));
    sent.put("no header", () -> OnlineEventApi.send(session.hook(), null, body));
    for (String garbled :
        List.of("", "x", "t=" + t, "t=" + t + ",li=", "li=" + "0".repeat(64), good.replace("t=", "t=x")))
      sent.put("the header " + garbled, () -> OnlineEventApi.send(session.hook(), garbled, body));
    sent.put(
        "another business's secret, to this hook",
        () ->
            OnlineEventApi.send(
                session.hook(), Signed.header(theirs.secret(), Mode.LIVE, AT, body), body));
    sent.put(
        "a changed body",
        () -> OnlineEventApi.send(session.hook(), good, body.replace("100000", "900000")));
    sent.put(
        "the value for a test endpoint",
        () ->
            OnlineEventApi.send(
                session.hook(), Signed.header(session.secret(), Mode.TEST, AT, body), body));
    sent.put("from the future", () -> session.tells(AT.plusSeconds(301), body));
    eachIs(404, List.of(), sent, s, other);

    session.tells(AT.plusSeconds(300), body).then().statusCode(200);
  }

  // T5, T7, T23
  @Test
  void whatCountyHasNoUseForIsTakenAndLeavesNoTrace() throws SQLException {
    var s = shop("online-unused", 'u');
    var other = shop("online-unused-by", 'v');
    var session = opened(s);
    Map<String, Supplier<Response>> sent = new LinkedHashMap<>();
    sent.put(
        "an event of another business's session",
        () ->
            opened(other, session.session())
                .tells(AT, Sessions.envelope(Sessions.PAID, session.pays(100_000))));
    sent.put(
        "an unknown session",
        () -> opened(s, "cs_of_nobody").paid(AT, 100_000));
    sent.put(
        "another type",
        () -> session.tells(AT, Sessions.envelope("payment.paid", session.pays(100_000))));
    sent.put(
        "another type in the other shape",
        () -> session.tells(AT, Sessions.flat("payment.failed", session.pays(100_000))));
    eachIs(200, List.of(), sent, s, other);
  }

  /** The endpoint of this shop, with an event of this session. */
  private OnlineEventApi.Opened opened(PaymentShop s, String session) {
    try {
      var own = opened(s);
      return new OnlineEventApi.Opened(session, own.hook(), own.secret(), own.mode());
    } catch (SQLException e) {
      throw new AssertionError(e);
    }
  }

  // T7: a third shape must not pass unseen, and is not sent again for ever.
  @Test
  void aSignedEventThatNamesNoTypeOrNoSessionIsTakenAndToldByTheConnectionAlone()
      throws SQLException {
    var s = shop("online-unnamed", 'n');
    var session = opened(s);
    Map<String, Supplier<Response>> sent = new LinkedHashMap<>();
    for (String body :
        List.of(
            "",
            "no JSON",
            "{}",
            "{\"data\":{\"id\":\"evt_1\",\"attributes\":{}}}",
            "{\"event\":\"" + Sessions.PAID + "\",\"session\":" + session.pays(100_000) + "}",
            Sessions.envelope(Sessions.PAID, "{\"type\":\"checkout_session\"}"),
            Sessions.flat(Sessions.PAID, "null")))
      sent.put(body, () -> session.tells(AT, body));
    eachIs(
        200,
        List.of(
            "WARN Online payments: connection "
                + id(s, "connection_id")
                + ", an event was UNNAMED"),
        sent,
        s);
  }

  // T8
  @Test
  void aSignedEventOfASessionThatCannotBeUnderstoodIsSentAgainAndToldByTheSessionAlone()
      throws SQLException {
    var s = shop("online-not-understood", 'q');
    var session = opened(s);
    String id = "\"" + Sessions.paymentOf(session.session()) + "\"";
    String qr = "{\"type\":\"qrph\"}";
    Map<String, Supplier<Response>> sent = new LinkedHashMap<>();
    sent.put(
        "no payment",
        () -> session.tells(AT, Sessions.envelope(Sessions.PAID, session.holds())));
    Map<String, String> payments = new LinkedHashMap<>();
    payments.put("one pending", Sessions.payment(id, "\"pending\"", "100000", "\"PHP\"", qr));
    payments.put("dollars", Sessions.payment(id, "\"paid\"", "100000", "\"USD\"", qr));
    payments.put("no currency", Sessions.payment(id, "\"paid\"", "100000", null, qr));
    for (String amount : new String[] {null, "0", "-1", "1000.5", "\"100000\"", "1000000000000"})
      payments.put("amount " + amount, Sessions.payment(id, "\"paid\"", amount, "\"PHP\"", qr));
    payments.forEach(
        (name, payment) ->
            sent.put(
                name,
                () -> session.tells(AT, Sessions.envelope(Sessions.PAID, session.holds(payment)))));
    eachIs(
        503,
        List.of(
            "WARN Online payments: session "
                + id(s, "id")
                + ", what PayMongo tells of it was NOT_UNDERSTOOD"),
        sent,
        s);
  }

  // T12: the deployment's key was changed without the one before.
  @Test
  void anEventForAConnectionWhoseSecretDoesNotOpenIsSentAgainAndTold() throws SQLException {
    var s = shop("online-sealed", 'd');
    var session = opened(s);
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "UPDATE payment_connection SET webhook_sealed = key_sealed WHERE tenant_id = ?",
          s.tenant());
    }
    eachIs(
        503,
        List.of(
            "WARN Online payments: connection "
                + id(s, "connection_id")
                + ", an event was UNREADABLE"),
        Map.of("a good event", () -> session.paid(AT, 100_000)),
        s);
  }

  // T22
  @Test
  void anUnsignedEventRunsOneStatementAndWaitsForNobody() throws SQLException {
    var s = shop("online-flood", 'l');
    var session = opened(s);
    String body = Sessions.envelope(Sessions.PAID, session.pays(100_000));
    Runnable unsigned =
        () -> OnlineEventApi.send(session.hook(), "t=1,li=0", body).then().statusCode(404);
    assertEquals(1, CountStatementHook.statementsOf(unsigned));
    assertEquals(
        0,
        CountStatementHook.statementsOf(
            () -> OnlineEventApi.send("x", "t=1,li=0", body).then().statusCode(404)),
        "what no hook can be is looked up nowhere");
    try (Connection holder = source.getConnection()) {
      holder.setAutoCommit(false);
      for (String table : List.of("payment_connection", "payment_session", "reseller"))
        TestSql.rows(
            holder, "SELECT id FROM " + table + " WHERE tenant_id = ? FOR UPDATE", s.tenant());
      TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", s.tenant());
      unsigned.run();
      holder.rollback();
    }
  }

  // T7
  @Test
  void aBodyOf256KibIsReadAndOneByteMoreIsRefusedBeforeAnythingIsAsked() throws SQLException {
    var s = shop("online-large", 'k');
    var session = opened(s);
    String body = Sessions.envelope(Sessions.PAID, session.pays(100_000));
    String largest = body + " ".repeat(262_144 - body.length());
    eachIs(413, List.of(), Map.of("one byte more", () -> session.tells(AT, largest + " ")), s);
    assertEquals(
        0,
        CountStatementHook.statementsOf(
            () ->
                OnlineEventApi.send(session.hook(), null, largest + " ")
                    .then()
                    .statusCode(413)
                    .contentType("application/problem+json")));
    session.tells(AT, largest).then().statusCode(200);
  }
}
