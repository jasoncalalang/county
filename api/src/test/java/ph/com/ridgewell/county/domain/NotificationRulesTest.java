package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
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

  @Test
  void theListGoesBackThirtyDaysFromNow() {
    assertEquals(
        Instant.parse("2026-12-02T07:00:00Z"),
        NotificationRules.shownSince(Instant.parse("2027-01-01T07:00:00Z")));
  }
}
