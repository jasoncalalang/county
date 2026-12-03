package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * A search text can name an order or a quote by its number (plan PI4, D1). The number is written
 * as the screen writes it, and anything else is a name to search for, not a number.
 */
class PagingTest {
  private static final String ORDER = "#";
  private static final String QUOTE = "#Q";

  @Test
  void anOrderNumberIsDigitsWithOrWithoutTheHash() {
    assertEquals(OptionalLong.of(12), Paging.number("12", ORDER));
    assertEquals(OptionalLong.of(12), Paging.number("#12", ORDER));
  }

  @Test
  void aQuoteNumberIsDigitsWithTheQOrTheHashAndQInAnyCase() {
    for (String text : List.of("7", "Q7", "q7", "#Q7", "#q7"))
      assertEquals(OptionalLong.of(7), Paging.number(text, QUOTE), text);
  }

  @Test
  void leadingZerosAreTheSameNumberAndEighteenDigitsAreTheMostAccepted() {
    assertEquals(OptionalLong.of(7), Paging.number("007", ORDER));
    assertEquals(OptionalLong.of(999_999_999_999_999_999L), Paging.number("9".repeat(18), ORDER));
  }

  @Test
  void whatIsNotADigitStringOfThatKindIsNoNumber() {
    for (String text :
        List.of(
            "12a", "a12", "-1", "+12", "1 2", "1.5", "1_2", "0", "00", "#0", "#", "",
            "9".repeat(19), "#" + "9".repeat(19), "#12#", "##12", "１２", "٣"))
      assertEquals(OptionalLong.empty(), Paging.number(text, ORDER), "order: " + text);
    for (String text :
        List.of("Q", "#Q", "Q0", "Q-1", "Q7a", "QQ7", "#QQ7", "#Q#7", "Q" + "9".repeat(19), ""))
      assertEquals(OptionalLong.empty(), Paging.number(text, QUOTE), "quote: " + text);
  }

  @Test
  void anOrderTextIsNotAQuoteNumberAndTheOtherWayRound() {
    assertEquals(OptionalLong.empty(), Paging.number("Q7", ORDER));
    assertEquals(OptionalLong.empty(), Paging.number("#Q7", ORDER));
    assertEquals(OptionalLong.empty(), Paging.number("#7", QUOTE));
  }
}
