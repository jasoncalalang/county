package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.SEND;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.message;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.CapturedLog;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.persistence.DispatchTimer;
import ph.com.ridgewell.county.persistence.SmsConnections;
import ph.com.ridgewell.county.persistence.SmsRound;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** What a round sends, to whom and how often (plan PI19, C-O1 to C-O5). */
@QuarkusTest
class SmsRoundApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  private static final String CONFIRMED =
      "Order 4 from Rosa Meats is confirmed for delivery on Sat, Jan 2. Total P200.00.";
  private static final String CANCELLED = "Order 4 from Rosa Meats was cancelled by the supplier.";

  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject SmsConnections connections;
  @Inject SmsRound round;
  @Inject DispatchTimer timer;

  @BeforeEach
  void onTheShopsDay() throws SQLException {
    SmsFixtures.nothingLeft(source);
    semaphore.reset();
    clock.pin(AT);
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, owner);
      TestSql.execute(c, "UPDATE business SET name = 'Rosa Meats' WHERE id = ?", s.tenant());
      return s;
    }
  }

  private List<Map<String, Object>> stored(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SmsFixtures.messages(c, s.tenant());
    }
  }

  /** What Semaphore was asked to send since the last reset, each as the fields of its form. */
  private List<Map<String, String>> sent() {
    return semaphore.texts().stream().map(FakeSemaphore.Call::form).toList();
  }

  // C-O1: from the switch to the text.
  @Test
  @TestSecurity(
      user = "sms-round",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-round")})
  void aResellerIsTextedOnceThatTheirOrderIsConfirmedAndOnceThatItIsCancelled()
      throws SQLException {
    var s = shop("sms-round");
    SmsApi.connect(key('r'), "ROSA").then().statusCode(200);
    SmsApi.start(s.rosa().id()).then().statusCode(200);
    PaymentApi.confirm(s.rosa().placed()).then().statusCode(200);
    assertEquals(List.of(), sent());
    semaphore.answers(SEND, 200, "[" + message(771, "Pending") + "]");

    assertEquals(0, round.run());

    var confirmed =
        Map.of(
            "apikey", key('r'), "number", "639171234567", "message", CONFIRMED, "sendername",
            "ROSA");
    assertEquals(List.of(confirmed), sent());
    var text = stored(s).getFirst();
    assertEquals("sent", text.get("state"));
    assertEquals(AT, AuditRows.instant(text.get("claimed_at")));
    assertEquals("771", text.get("provider_ref"));

    assertEquals(0, round.run());
    assertEquals(List.of(confirmed), sent());

    SmsApi.connect(key('s')).then().statusCode(200);
    PaymentApi.cancel(s.rosa().placed()).then().statusCode(200);
    assertEquals(0, round.run());
    assertEquals(
        List.of(
            confirmed,
            Map.of("apikey", key('s'), "number", "639171234567", "message", CANCELLED)),
        sent());
    assertEquals(List.of("sent", "sent"), stored(s).stream().map(t -> t.get("state")).toList());
  }

  /** Rosa's business texts her, and her order was confirmed then: a text waits. */
  private PaymentShop waiting(Instant at) throws SQLException {
    var s = texting();
    confirmed(s, at);
    return s;
  }

  /** A business that is connected and texts Rosa. */
  private PaymentShop texting() throws SQLException {
    String owner = "sms-round-" + UUID.randomUUID();
    var s = shop(owner);
    connections.connect(owner, new Secret(key('w')), null);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE reseller SET sms = true WHERE id = ?", s.rosa().id());
    }
    return s;
  }

  /** Rosa's order is confirmed, and the text of it waits since then. */
  private void confirmed(PaymentShop s, Instant at) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE sales_order SET status = 'confirmed' WHERE id = ?", s.rosa().placed());
      SmsFixtures.waiting(c, s, s.rosa(), "confirmed", at);
    }
  }

  private List<String> words() {
    return sent().stream().map(form -> form.get("message")).toList();
  }

  // C-O2, T21: nobody is texted at night, whenever the text was due.
  @Test
  void aTextOfTheEveningWaitsUntilSevenInTheMorning() throws SQLException {
    var confirmed = TestClock.manila(PaymentShop.TODAY + "T21:30:00");
    waiting(confirmed);
    for (String closed :
        List.of(PaymentShop.TODAY + "T21:30:00", "2027-01-01T00:00:00", "2027-01-01T06:59:59")) {
      clock.pin(TestClock.manila(closed));
      assertEquals(0, round.run());
      assertEquals(List.of(), sent(), closed);
    }
    clock.pin(TestClock.manila("2027-01-01T07:00:00"));
    assertEquals(0, round.run());
    assertEquals(List.of(CONFIRMED), words());
  }

  // C-O2: what was due in the day and was not seen to in time.
  @Test
  void aTextOfTheDayThatNoRoundSawToWaitsForTheMorningToo() throws SQLException {
    var s = waiting(TestClock.manila(PaymentShop.TODAY + "T20:59:00"));
    clock.pin(TestClock.manila(PaymentShop.TODAY + "T21:00:00"));
    assertEquals(0, round.run());
    assertEquals(List.of(), sent());
    assertEquals("pending", stored(s).getFirst().get("state"));

    clock.pin(TestClock.manila("2027-01-01T07:00:00"));
    assertEquals(0, round.run());
    assertEquals(List.of(CONFIRMED), words());
  }

  /** Changes one thing of a business that texts Rosa, once the text waits. */
  private interface Meanwhile {
    void happens(Connection c, PaymentShop s) throws SQLException;
  }

  private static Meanwhile sql(String statement) {
    return (c, s) -> assertEquals(1, TestSql.execute(c, statement, s.tenant()), statement);
  }

  private static Meanwhile rosa(String set) {
    return sql("UPDATE reseller SET " + set + " WHERE tenant_id = ? AND name = 'Rosa'");
  }

  /** What is not sent any more, by what happened since it was made and the reason that is kept. */
  private static Map<String, Meanwhile> reasons() {
    Map<String, Meanwhile> reasons = new LinkedHashMap<>();
    reasons.put("switched_off", rosa("sms = false"));
    reasons.put("blocked", rosa("status = 'blocked'"));
    reasons.put(
        "not_connected",
        sql("UPDATE sms_connection SET key_sealed = NULL, ended_at = now() WHERE tenant_id = ?"));
    reasons.put(
        "overtaken",
        (c, s) ->
            TestSql.execute(
                c,
                "UPDATE sales_order SET status = 'cancelled' WHERE id = ?",
                s.rosa().placed()));
    reasons.put("no_number", rosa("mobile = '+63281234567'"));
    return reasons;
  }

  // C-O3, T21
  @Test
  void aTextIsNotSentForWhatHappenedMeanwhileAndTheReasonIsKept() throws SQLException {
    for (var reason : reasons().entrySet()) {
      var s = waiting(AT);
      try (Connection c = source.getConnection()) {
        reason.getValue().happens(c, s);
      }
      assertEquals(0, round.run());
      assertEquals(List.of(), sent(), reason.getKey());
      var text = stored(s).getFirst();
      assertEquals("skipped", text.get("state"));
      assertEquals(reason.getKey(), text.get("reason"));
      // That was its business's turn, as the sending of one is.
      assertEquals(Timestamp.from(AT), text.get("claimed_at"), reason.getKey());
    }
  }

  // C-O3: an account whose key was lost is none that texts can be sent with.
  @Test
  void aTextIsNotSentWithAKeyThatDoesNotOpen() throws SQLException {
    var s = waiting(AT);
    try (Connection c = source.getConnection()) {
      sql("UPDATE sms_connection SET key_sealed = 'v1.none.none' WHERE tenant_id = ?")
          .happens(c, s);
    }
    assertEquals(0, round.run());
    assertEquals(List.of(), sent());
    assertEquals("not_connected", stored(s).getFirst().get("reason"));
  }

  // C-O3, T26: after a day without rounds nobody is told of yesterday.
  @Test
  void aTextOfMoreThanEighteenHoursAgoIsNotSent() throws SQLException {
    var s = texting();
    confirmed(s, AT.minus(Duration.ofHours(18)).minusSeconds(1));
    assertEquals(0, round.run());
    assertEquals(List.of(), sent());
    assertEquals("expired", stored(s).getFirst().get("reason"));

    confirmed(s, AT.minus(Duration.ofHours(18)));
    assertEquals(0, round.run());
    assertEquals(List.of(CONFIRMED), words());
  }

  // C-O3: the one text that says how the order stands is the one that goes.
  @Test
  void ofAnOrderConfirmedAndCancelledInTheNightOnlyTheCancelIsTexted() throws SQLException {
    var s = waiting(TestClock.manila(PaymentShop.TODAY + "T22:00:00"));
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE sales_order SET status = 'cancelled' WHERE id = ?", s.rosa().placed());
      SmsFixtures.waiting(
          c, s, s.rosa(), "cancelled", TestClock.manila(PaymentShop.TODAY + "T22:05:00"));
    }
    clock.pin(TestClock.manila("2027-01-01T07:00:00"));
    assertEquals(0, round.run());
    assertEquals(List.of(CANCELLED), words());
    assertEquals(
        Arrays.asList("overtaken", null), stored(s).stream().map(t -> t.get("reason")).toList());
  }

  // C-O4, T20: Semaphore cannot tell a text sent twice from two, so none is sent again.
  @Test
  void aTextThatDidNotGoOrOfWhichNobodyKnowsIsNeverSentAgain() throws SQLException {
    Map<String, Runnable> answers = new LinkedHashMap<>();
    answers.put(
        "failed", () -> semaphore.answers(SEND, 200, "[" + message(5, "Failed") + "]"));
    answers.put("unknown", () -> semaphore.answers(SEND, 500, "[" + message(5, "Failed") + "]"));
    for (var answer : answers.entrySet()) {
      semaphore.reset();
      answer.getValue().run();
      var s = waiting(AT);

      assertEquals(1, round.run(), answer.getKey());
      assertEquals(List.of(CONFIRMED), words());

      semaphore.reset();
      for (Instant later : List.of(AT, AT.plus(Duration.ofHours(1)))) {
        clock.pin(later);
        assertEquals(0, round.run());
      }
      assertEquals(List.of(), sent());
      var text = stored(s).getFirst();
      assertEquals(answer.getKey(), text.get("state"));
      assertEquals(null, text.get("provider_ref"));
      clock.pin(AT);
    }
  }

  // C-X1, T8, T13: whoever runs the deployment reads how many, and no log says who or what.
  @Test
  void aRoundOfWhichSemaphoreTakesNoTextWritesOneLineWithACount() throws SQLException {
    try (var log = CapturedLog.ofEverything()) {
      for (Runnable answer :
          List.<Runnable>of(
              () -> semaphore.answers(SEND, 200, "[" + message(5, "Failed") + "]"),
              () -> semaphore.hangsUp(SEND))) {
        answer.run();
        waiting(AT);
        waiting(AT);
        timer.text();
      }
      semaphore.reset();
      waiting(AT);
      // A round with nothing to say says nothing.
      timer.text();

      String line = "WARN Notifications by SMS: 2 were not sent in this round";
      assertEquals(
          List.of(line, line),
          log.lines().stream().filter(text -> text.contains("Notifications by")).toList());
      assertEquals(
          List.of(),
          log.lines().stream()
              .filter(
                  text ->
                      List.of("9171234567", "wwwwwwww", "Rosa", "Order 4", "example.test").stream()
                          .anyMatch(text::contains))
              .toList());
    }
  }

  // C-O4: a pod died between the sending and the writing down.
  @Test
  void aTextWhoseSendingWasBegunAndNeverRecordedIsNotSentAgain() throws SQLException {
    var s = waiting(AT);
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "UPDATE sms_message SET state = 'sending', claimed_at = at WHERE tenant_id = ?",
          s.tenant());
    }
    clock.pin(AT.plus(Duration.ofHours(1)));
    assertEquals(0, round.run());
    assertEquals(List.of(), sent());
    assertEquals("sending", stored(s).getFirst().get("state"));
  }

  // C-O5, T5: whoever has the business do it, a reseller costs it six texts a day at most.
  @Test
  void theSeventhTextOfAResellerInAManilaDayIsNotSent() throws SQLException {
    var s = texting();
    var midnight = TestClock.manila(PaymentShop.TODAY + "T00:00:00");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE reseller SET sms = true WHERE id = ?", s.ben().id());
      for (var buyer : List.of(s.rosa(), s.ben()))
        TestSql.execute(
            c, "UPDATE sales_order SET status = 'confirmed' WHERE id = ?", buyer.placed());
      // Of the day before, and of another reseller: neither counts.
      for (int text = 1; text <= 6; text++)
        SmsFixtures.waiting(c, s, s.rosa(), "confirmed", midnight.minusSeconds(1));
      SmsFixtures.waiting(c, s, s.ben(), "confirmed", midnight);
      for (int text = 1; text <= 7; text++)
        SmsFixtures.waiting(c, s, s.rosa(), "confirmed", midnight);
    }
    while (stored(s).stream().anyMatch(text -> text.get("state").equals("pending")))
      assertEquals(0, round.run());

    assertEquals(13, sent().size());
    var states = new ArrayList<>(Collections.nCopies(13, "sent"));
    states.add("skipped");
    assertEquals(states, stored(s).stream().map(text -> text.get("state")).toList());
    assertEquals("limit", stored(s).getLast().get("reason"));
  }

  // T18: what one business has waiting holds up nobody else's, and a round comes to an end.
  @Test
  void theTextsOfOneBusinessHoldUpNoOtherBusinesssAndARoundTakesTwenty() throws SQLException {
    var many = texting();
    try (Connection c = source.getConnection()) {
      for (int reseller = 1; reseller <= 5; reseller++) {
        var texted = textedToo(c, many, reseller);
        for (int text = 1; text <= 5; text++)
          SmsFixtures.waiting(c, many, texted, "cancelled", AT.minusSeconds(60));
      }
    }
    var one = waiting(AT);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE business SET name = 'Nena' WHERE id = ?", one.tenant());
    }

    assertEquals(0, round.run());

    assertEquals("sent", stored(one).getFirst().get("state"));
    assertEquals("Order 4 from Nena", words().get(1).substring(0, 17));
    assertEquals(6, pending(many), "19 of the 25 were sent beside the one");

    assertEquals(0, round.run());
    assertEquals(0, pending(many));
  }

  /** One more reseller of the business who is texted, with an order that is placed. */
  private static PaymentShop.Buyer textedToo(Connection c, PaymentShop s, int number)
      throws SQLException {
    long id = ReportFixtures.reseller(c, s.tenant(), "Nena " + number, "+63917123460" + number);
    TestSql.execute(c, "UPDATE reseller SET sms = true WHERE id = ?", id);
    long order =
        PaymentShop.order(c, s.tenant(), s.ham(), id, 10 + number, "placed", "2027-01-02", "2");
    return new PaymentShop.Buyer(id, null, 0, 0, 0, order);
  }

  private long pending(PaymentShop s) throws SQLException {
    return stored(s).stream().filter(text -> text.get("state").equals("pending")).count();
  }
}
