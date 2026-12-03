package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MinimumOrderTest {
  private static boolean met(String minimum, String alreadyOrdered, String quantity) {
    return MinimumOrder.met(
        new BigDecimal(minimum), new BigDecimal(alreadyOrdered), new BigDecimal(quantity));
  }

  @Test
  void noMinimumIsAlwaysMet() {
    assertTrue(met("0", "0", "0.001"));
    assertTrue(met("0.000", "0", "1"));
  }

  @Test
  void aQuantityBelowTheMinimumIsNotMetByThePennyOfAFraction() {
    assertFalse(met("2.5", "0", "2.499"));
  }

  @Test
  void aQuantityAtTheMinimumIsMet() {
    assertTrue(met("2.5", "0", "2.5"));
    assertTrue(met("2.5", "0", "2.500"));
  }

  @Test
  void whatIsAlreadyOrderedCountsTowardTheMinimum() {
    assertTrue(met("2.5", "2", "0.5"));
    assertFalse(met("2.5", "2", "0.499"));
  }
}
