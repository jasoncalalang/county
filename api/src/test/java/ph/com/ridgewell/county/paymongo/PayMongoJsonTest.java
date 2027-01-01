package ph.com.ridgewell.county.paymongo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.paymongo.Sessions.PAID;
import static ph.com.ridgewell.county.paymongo.Sessions.envelope;
import static ph.com.ridgewell.county.paymongo.Sessions.flat;
import static ph.com.ridgewell.county.paymongo.Sessions.paid;
import static ph.com.ridgewell.county.paymongo.Sessions.payment;
import static ph.com.ridgewell.county.paymongo.Sessions.read;
import static ph.com.ridgewell.county.paymongo.Sessions.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.OnlineRecords.Arrival;
import ph.com.ridgewell.county.domain.OnlineRecords.Kind;
import ph.com.ridgewell.county.domain.OnlineRecords.Reading;
import ph.com.ridgewell.county.paymongo.PayMongoJson.Event;
import ph.com.ridgewell.county.paymongo.PayMongoJson.Topic;

/** Plan PI17, B-J1 (T7, T8, T19, T26, T31): what county reads of PayMongo's bodies, and no more. */
class PayMongoJsonTest {
  private static final Reading CAME =
      new Reading(Kind.PAID, new Arrival("pay_1", new BigDecimal("1000.00"), "qrph"));

  private static Event event(String body) {
    return PayMongoJson.event(body.getBytes(StandardCharsets.UTF_8));
  }

  private static Reading reading(String body) throws IOException {
    return PayMongoJson.reading(new ObjectMapper().readTree(body));
  }

  private static Kind kind(String status, String... payments) throws IOException {
    var reading = reading(read(session("cs_1", status, payments)));
    assertEquals(reading.kind() == Kind.PAID, reading.arrival() != null, status);
    return reading.kind();
  }

  @Test
  void aPaidSessionIsReadFromEitherShapeOfTheEvent() {
    String session = session("cs_1", "\"active\"", paid("cs_1", 100_000));
    var expected = new Event(Topic.PAID_SESSION, "cs_1", CAME);
    assertEquals(expected, event(envelope(PAID, session)));
    assertEquals(expected, event(flat(PAID, session)));
  }

  // T19
  @Test
  void thePayersNameEmailAndPhoneAreNotOfWhatIsRead() {
    String said =
        event(envelope(PAID, session("cs_1", "\"active\"", paid("cs_1", 100_000)))).toString();
    for (String of : List.of("Nenita", "example.test", "0917"))
      assertFalse(said.contains(of), said);
  }

  // T7
  @Test
  void anotherTypeAndWhatNamesNoTypeOrNoSessionAreToldApart() {
    String session = session("cs_1", "\"active\"", paid("cs_1", 100_000));
    for (String type : List.of("payment.refunded", "source.chargeable", PAID + "x"))
      for (String body : List.of(envelope(type, session), flat(type, session)))
        assertEquals(new Event(Topic.ANOTHER, null, null), event(body), body);
    List<String> unnamed =
        new ArrayList<>(List.of("", "not JSON", "[]", "1", "null", "{}", "{\"data\":1}"));
    unnamed.add("{\"data\":{\"data\":" + session + "}}");
    unnamed.add(
        "{\"data\":{\"id\":\"evt_1\",\"type\":\"event\",\"attributes\":{\"data\":" + session + "}}}");
    unnamed.add("{\"data\":{\"type\":1,\"data\":" + session + "}}");
    for (String id : List.of("", " ", "cs 1", "<b>", "c".repeat(61))) {
      unnamed.add(envelope(PAID, session(id, "\"active\"", paid("cs_1", 100_000))));
      unnamed.add(flat(PAID, session(id, "\"active\"", paid("cs_1", 100_000))));
    }
    unnamed.add(envelope(PAID, "{}"));
    unnamed.add(flat(PAID, "null"));
    for (String body : unnamed)
      assertEquals(new Event(Topic.UNNAMED, null, null), event(body), body);
  }

  // T8
  @Test
  void aPaidSessionWithNoPaymentThatCanBeUsedIsNamedAndNotRead() {
    String unpaid = payment("\"pay_1\"", "\"failed\"", "100000", "\"PHP\"", null);
    String dollars = payment("\"pay_1\"", "\"paid\"", "100000", "\"USD\"", null);
    for (String session :
        List.of(
            session("cs_1", "\"done\"", unpaid),
            session("cs_1", "\"done\""),
            session("cs_1", "\"active\"", dollars))) {
      var event = event(envelope(PAID, session));
      assertEquals(Topic.PAID_SESSION, event.topic());
      assertEquals("cs_1", event.sessionId());
      assertEquals(new Reading(Kind.NOT_UNDERSTOOD, null), event.reading());
    }
  }

  // T31: nothing but PayMongo's own word, as its pages spell it, says that a session is over.
  @Test
  void aStatusIsReadByItsLetterAndAnyOtherIsNotUnderstood() throws IOException {
    assertEquals(Kind.ACTIVE, kind("\"active\""));
    assertEquals(Kind.EXPIRED, kind("\"expired\""));
    for (String other :
        new String[] {
          null, "null", "1", "\"\"", "\"Expired\"", "\"expired \"", "\"cancelled\"", "\"succeeded\""
        }) assertEquals(Kind.NOT_UNDERSTOOD, kind(other), other);
    for (String body : List.of("{}", "[]", "{\"data\":null}", "{\"data\":{\"attributes\":1}}"))
      assertEquals(new Reading(Kind.NOT_UNDERSTOOD, null), reading(body), body);
  }

  // T31
  @Test
  void aPaidPaymentComesBeforeTheStatusOfItsSession() throws IOException {
    String failed = payment("\"pay_0\"", "\"failed\"", "100000", "\"PHP\"", null);
    for (String status : new String[] {"\"active\"", "\"expired\"", "\"done\"", null})
      assertEquals(
          CAME, reading(read(session("cs_1", status, failed, paid("cs_1", 100_000)))), status);
    assertEquals(Kind.ACTIVE, kind("\"active\"", failed));
    assertEquals(Kind.EXPIRED, kind("\"expired\"", failed));
  }

  // T31, T8
  @Test
  void aPaidPaymentWhoseMoneyCannotBeUsedIsNotUnderstoodWhateverTheStatus() throws IOException {
    String source = "{\"type\":\"qrph\"}";
    List<String> payments = new ArrayList<>();
    for (String currency : new String[] {"\"USD\"", "\"php\"", "1", "null", null})
      payments.add(payment("\"pay_1\"", "\"paid\"", "100000", currency, source));
    for (String amount :
        new String[] {
          "0", "-1", "1000000000000", "1e30", "99999999999999999999", "100.5", "\"100000\"", "null",
          null
        }) payments.add(payment("\"pay_1\"", "\"paid\"", amount, "\"PHP\"", source));
    for (String payment : payments)
      for (String status : List.of("\"active\"", "\"expired\""))
        assertEquals(Kind.NOT_UNDERSTOOD, kind(status, payment), payment);
  }

  // T26
  @Test
  void anIdOrAChannelOutsideItsFormIsDroppedAndTheMoneyIsStillRead() throws IOException {
    BigDecimal pesos = new BigDecimal("1000.00");
    for (String source :
        new String[] {
          null, "null", "{}", "\"qrph\"", "{\"type\":1}", "{\"type\":\"\"}",
          "{\"type\":\"<b>x</b>\"}", "{\"type\":\"QRPH\"}", "{\"type\":\"" + "q".repeat(21) + "\"}"
        })
      assertEquals(
          new Arrival("pay_1", pesos, null),
          reading(
                  read(
                      session(
                          "cs_1",
                          "\"active\"",
                          payment("\"pay_1\"", "\"paid\"", "100000", "\"PHP\"", source))))
              .arrival(),
          source);
    for (String id :
        new String[] {null, "null", "1", "\"\"", "\"<b>\"", "\"" + "p".repeat(61) + "\""})
      assertEquals(
          new Arrival("", pesos, "gcash_2"),
          reading(
                  read(
                      session(
                          "cs_1",
                          "\"active\"",
                          payment(id, "\"paid\"", "100000", "\"PHP\"", "{\"type\":\"gcash_2\"}"))))
              .arrival(),
          id);
  }
}
