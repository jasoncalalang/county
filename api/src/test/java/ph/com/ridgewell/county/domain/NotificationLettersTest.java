package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.NotificationLetters.Letter;
import ph.com.ridgewell.county.domain.NotificationRules.Kind;

/** What a member is mailed of each thing that happened (plan PI19, B-D1, T6). */
class NotificationLettersTest {
  private static final String SITE = "https://county.example.ph";

  /** The letter of something numbered 12 whose page is 345. */
  private static Letter letter(Kind kind) {
    LocalDate delivery = kind == Kind.QUOTE_DECLINED ? null : LocalDate.parse("2027-01-05");
    return NotificationLetters.letter(kind, 12, delivery, 345, SITE);
  }

  private static Letter expected(String subject, String happened, String page) {
    return new Letter(
        subject,
        happened
            + "\n\nhttps://county.example.ph/"
            + page
            + "\n\nYou get this because email is on for you in county."
            + " Turn it off: https://county.example.ph/notifications\n");
  }

  @Test
  void eachKindHasItsOwnWordsAndTheAddressOfItsPage() {
    Map<Kind, Letter> expected = new EnumMap<>(Kind.class);
    expected.put(
        Kind.ORDER_PLACED,
        expected(
            "New order 12",
            "A reseller placed order 12, for delivery on 2027-01-05.",
            "orders/345"));
    expected.put(
        Kind.ORDER_CANCELLED,
        expected(
            "Order 12 cancelled",
            "A reseller cancelled order 12, which was for delivery on 2027-01-05.",
            "orders/345"));
    expected.put(
        Kind.QUOTE_ACCEPTED,
        expected(
            "Quote 12 accepted",
            "A reseller accepted quote 12. Its order is for delivery on 2027-01-05.",
            "quotes/345"));
    expected.put(
        Kind.QUOTE_DECLINED,
        expected("Quote 12 declined", "A reseller declined quote 12.", "quotes/345"));
    expected.put(
        Kind.DISCREPANCY_REPORTED,
        expected(
            "Problem with the delivery of order 12",
            "A reseller reported a problem with the delivery of order 12, of 2027-01-05.",
            "orders/345"));
    expected.put(
        Kind.PAID_ONLINE,
        expected(
            "Online payment for order 12",
            "An online payment came in for order 12, for delivery on 2027-01-05.",
            "orders/345"));
    Map<Kind, Letter> written = new EnumMap<>(Kind.class);
    for (Kind kind : Kind.values()) written.put(kind, letter(kind));
    assertEquals(expected, written);
  }

  // T6: nothing else can differ between two letters of a kind, so nothing typed can be in one.
  @Test
  void onlyTheNumberTheDateTheIdAndTheAddressVary() {
    for (Kind kind : Kind.values()) {
      boolean dated = kind != Kind.QUOTE_DECLINED;
      var other =
          NotificationLetters.letter(
              kind, 77, dated ? LocalDate.parse("2028-02-29") : null, 901, "http://localhost:3000");
      assertEquals(
          other,
          new Letter(
              letter(kind).subject().replace("12", "77"),
              letter(kind)
                  .text()
                  .replace("2027-01-05", "2028-02-29")
                  .replace(SITE, "http://localhost:3000")
                  .replace("/345", "/901")
                  .replace("12", "77")));
    }
  }

  @Test
  void aSubjectIsOneLineOfPlainAscii() {
    for (Kind kind : Kind.values()) {
      String subject = letter(kind).subject();
      assertFalse(subject.isBlank(), kind.wire());
      assertEquals(true, subject.chars().allMatch(c -> c >= ' ' && c < 127), subject);
      assertEquals(
          true,
          letter(kind).text().chars().allMatch(c -> c == '\n' || c >= ' ' && c < 127),
          kind.wire());
    }
  }
}
