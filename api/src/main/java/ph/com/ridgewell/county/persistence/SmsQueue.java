package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import ph.com.ridgewell.county.domain.SmsRules.Kind;

/**
 * Makes the texts that are to go (ADR 0028): one for an order that its business confirmed or
 * cancelled, in the transaction of that, when the reseller is texted and the business has a
 * Semaphore account. It reads that and locks nothing, as {@link Notices} does.
 */
@ApplicationScoped
public class SmsQueue {
  private static final String TEXTED =
      "select count(r) from Reseller r where r.tenantId = :tenant and r.id = :id and r.sms"
          + " and exists (select 1 from SmsConnection c"
          + " where c.tenantId = r.tenantId and c.endedAt is null)";

  /** The business confirmed an order. */
  public void confirmed(SalesOrder order) {
    write(order, Kind.CONFIRMED, order.confirmedAt);
  }

  /** The business cancelled an order. */
  public void cancelled(SalesOrder order) {
    write(order, Kind.CANCELLED, order.cancelledAt);
  }

  private static void write(SalesOrder order, Kind kind, Instant at) {
    if (texted(order)) SmsMessage.of(order, kind, at).persist();
  }

  private static boolean texted(SalesOrder order) {
    return Reseller.getEntityManager()
            .createQuery(TEXTED, Long.class)
            .setParameter("tenant", order.tenantId)
            .setParameter("id", order.resellerId)
            .getSingleResult()
        > 0;
  }
}
