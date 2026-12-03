package ph.com.ridgewell.county.persistence;

import java.util.Arrays;
import ph.com.ridgewell.county.domain.Results;

/** The one mapping from a business row to what a service returns, shared by its services. */
final class BusinessResults {
  private BusinessResults() {}

  static Results.Business of(Business b) {
    return new Results.Business(
        b.id,
        b.name,
        b.cutoff,
        Arrays.asList(b.deliveryDays),
        b.orderWindowStart,
        b.orderWindowEnd,
        Arrays.asList(b.restrictedDays));
  }
}
