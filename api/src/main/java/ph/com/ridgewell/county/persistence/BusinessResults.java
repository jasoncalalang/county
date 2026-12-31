package ph.com.ridgewell.county.persistence;

import java.util.Arrays;
import ph.com.ridgewell.county.domain.Results;

/**
 * The one mapping from a business row to what a service returns, shared by its services. The
 * cut-off and the delivery days are its first branch's.
 */
final class BusinessResults {
  private BusinessResults() {}

  static Results.Business of(Business b, Branch first) {
    return new Results.Business(
        b.id,
        b.name,
        first.cutoff,
        Arrays.asList(first.deliveryDays),
        b.orderWindowStart,
        b.orderWindowEnd,
        Arrays.asList(b.restrictedDays));
  }
}
