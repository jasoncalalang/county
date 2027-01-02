package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.NotificationRules.EmailDay;
import ph.com.ridgewell.county.domain.NotificationRules.Kind;

/** What a member is told of, and for how long (plan PI19, A-R1). */
class NotificationRulesTest {
  @Test
  void aMemberIsToldOfSixThingsThatTheOtherSideDid() {
    assertEquals(
        List.of(
            "order_placed",
            "order_cancelled",
            "quote_accepted",
            "quote_declined",
            "discrepancy_reported",
            "paid_online"),
        Arrays.stream(Kind.values()).map(Wire::wire).toList());
  }

  // B-A1, T6: the characters that end an address, begin another or name who it is of.
  @Test
  void anAddressIsMailedOnlyIfItIsOneAndNothingElse() {
    for (String address :
        List.of(
            "rosa@example.test",
            "Rosa.Santos+county@mail.example.test",
            "o'neil_1-2@example.test",
            "peña@example.test"))
      assertTrue(NotificationRules.mailable(address), address);
    for (String address :
        new String[] {
          null,
          "",
          "rosa",
          "@",
          "@example.test",
          "rosa@",
          "rosa@example@example.test",
          "rosa santos@example.test",
          " rosa@example.test",
          "rosa@example.test ",
          "rosa@example.test\u00a0",
          "rosa@example.test\r\nBcc: x",
          "rosa@example.test\n",
          "rosa@example.test\r",
          "rosa\t@example.test",
          "rosa@example.test\0",
          "rosa@example.test\u0085",
          "rosa@example.test\u2028",
          "rosa@example.test\u200b",
          "<rosa@example.test>",
          "Rosa<rosa@example.test>",
          "(Rosa)rosa@example.test",
          "rosa,other@example.test",
          "rosa@example.test;",
          "rosa:@example.test",
          "\"rosa\"@example.test",
          "rosa@[example.test]",
          "rosa\\@example.test"
        }) assertFalse(NotificationRules.mailable(address), "" + address);
  }

  // Plan SF8, A1: everybody who wants it or nobody.
  @Test
  void anEventMakesEmailWhileItsBusinessStaysWithinAHundred() {
    assertTrue(NotificationRules.makesEmail(new EmailDay(0, 99, 0), 1));
    assertFalse(NotificationRules.makesEmail(new EmailDay(0, 100, 0), 1));
    assertFalse(NotificationRules.makesEmail(new EmailDay(0, 98, 0), 3));
  }

  // Plan SF8, A2. A business has 51 members at most, so a first event always fits.
  @Test
  void oneResellersEventsMakeAtMostHalf() {
    assertTrue(NotificationRules.makesEmail(new EmailDay(4, 40, 40), 10));
    assertFalse(NotificationRules.makesEmail(new EmailDay(4, 41, 41), 10));
    assertTrue(NotificationRules.makesEmail(new EmailDay(0, 0, 0), 51));
    assertFalse(NotificationRules.makesEmail(new EmailDay(1, 51, 51), 51));
  }

  // B-R1
  @Test
  void anEmailThatDidNotGoWaitsLongerEachTimeAndTwoHoursAtMost() {
    for (var wait : Map.of(1, 1, 2, 5, 3, 25, 4, 120, 5, 120, 100, 120).entrySet())
      assertEquals(
          Duration.ofMinutes(wait.getValue()), NotificationRules.retryAfter(wait.getKey()));
  }

  @Test
  void theListGoesBackThirtyDaysFromNow() {
    assertEquals(
        Instant.parse("2026-12-02T07:00:00Z"),
        NotificationRules.shownSince(Instant.parse("2027-01-01T07:00:00Z")));
  }
}
