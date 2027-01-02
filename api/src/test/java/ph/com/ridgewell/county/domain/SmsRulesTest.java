package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.SmsRules.Kind;
import ph.com.ridgewell.county.domain.SmsRules.Reason;
import ph.com.ridgewell.county.domain.SmsRules.State;

/** When a text goes, to what number and with what key (plan PI19, C-D2). */
class SmsRulesTest {
  private static Instant at(String time) {
    return TestClock.manila("2027-01-05T" + time);
  }

  private static List<String> wires(Wire[] values) {
    return Arrays.stream(values).map(Wire::wire).toList();
  }

  @Test
  void aTextIsOfOneOfTwoThingsAndStandsAtOneOfSixPoints() {
    assertEquals(List.of("confirmed", "cancelled"), wires(Kind.values()));
    assertEquals(
        List.of("pending", "sending", "sent", "failed", "unknown", "skipped"),
        wires(State.values()));
    assertEquals(
        List.of(
            "switched_off",
            "blocked",
            "not_connected",
            "overtaken",
            "expired",
            "limit",
            "no_number",
            "refused_text"),
        wires(Reason.values()));
  }

  @Test
  void textsGoFromSevenInTheMorningUntilNineInTheEveningInManila() {
    for (String open : List.of("07:00:00", "12:00:00", "20:59:59.999999"))
      assertTrue(SmsRules.open(at(open)), open);
    for (String closed : List.of("00:00:00", "06:59:59.999999", "21:00:00", "23:59:59"))
      assertFalse(SmsRules.open(at(closed)), closed);
  }

  @Test
  void aTextIsDueAtOnceOrAtTheNextSevenInTheMorning() {
    for (String open : List.of("07:00:00", "15:30:00", "20:59:59"))
      assertEquals(at(open), SmsRules.dueAt(at(open)));
    for (String early : List.of("00:00:00", "06:59:59"))
      assertEquals(at("07:00:00"), SmsRules.dueAt(at(early)));
    for (String late : List.of("21:00:00", "21:30:00", "23:59:59"))
      assertEquals(TestClock.manila("2027-01-06T07:00:00"), SmsRules.dueAt(at(late)));
    assertEquals(
        TestClock.manila("2027-01-01T07:00:00"),
        SmsRules.dueAt(TestClock.manila("2026-12-31T22:00:00")));
  }

  // One that was due at night is still worth it in the morning; one that missed the morning is not.
  @Test
  void aTextIsWorthSendingForEighteenHours() {
    var now = at("12:00:00");
    assertTrue(SmsRules.worth(now, now));
    assertTrue(SmsRules.worth(now.minus(Duration.ofHours(18)), now));
    assertFalse(SmsRules.worth(now.minus(Duration.ofHours(18)).minusMillis(1), now));
  }

  @Test
  void aKeyIsLettersAndDigits() {
    for (String key : List.of("k".repeat(8), "aB3".repeat(11), "9".repeat(100)))
      assertEquals(new Secret(key), SmsRules.key(new Secret(key)));
    for (String none :
        List.of(
            "",
            " ",
            "k".repeat(7),
            "k".repeat(101),
            "k".repeat(8) + " " + "k".repeat(8),
            "k".repeat(16) + "\n",
            "k".repeat(16) + "&number=1",
            "k".repeat(16) + "-")) {
      var refusal =
          assertThrows(
              IllegalArgumentException.class, () -> SmsRules.key(new Secret(none)), none);
      assertEquals("Enter the API key as Semaphore shows it: letters and digits", refusal.getMessage());
    }
  }

  @Test
  void aSenderNameIsUpToElevenLettersAndDigits() {
    for (String name : List.of("R", "ROSASBAKERY", "Rosa24"))
      assertEquals(name, SmsRules.senderName(name));
    assertEquals(null, SmsRules.senderName(null));
    for (String none :
        List.of("", " ", "ROSASBAKERYS", "Rosa.ph", "Rosa Bakery", "Ni\u00F1a", "Rosa\n")) {
      var refusal =
          assertThrows(IllegalArgumentException.class, () -> SmsRules.senderName(none), none);
      assertEquals(
          "Enter a sender name registered with Semaphore: up to 11 letters and digits",
          refusal.getMessage());
    }
  }

  @Test
  void aStoredNumberIsWrittenAsSemaphoreTakesIt() {
    assertEquals(Optional.of("639171234567"), SmsRules.number("+639171234567"));
    for (String none :
        new String[] {
          null, "", "09171234567", "639171234567", "+63917123456", "+6391712345678",
          "+639171234567,639170000000", "+639171234567\n", "+1 555 0100"
        }) assertEquals(Optional.empty(), SmsRules.number(none), none);
  }
}
