package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import ph.com.ridgewell.county.domain.Manila;
import ph.com.ridgewell.county.domain.NotificationRules.EmailDay;

/** Counts what happened in a business in the day of an event, and the emails made of it (ADR 0028). */
@ApplicationScoped
class EmailDays {
  private static final String COUNTS =
      """
      select count(distinct n.id) filter (where n.reseller_id = :resellerId and n.id < :event),
        count(d.id),
        count(d.id) filter (where n.reseller_id = :resellerId)
      from notification n
      left join email_delivery d on d.tenant_id = n.tenant_id and d.notification_id = n.id
      where n.tenant_id = :tenant and n.at >= :from and n.at < :to
      """;

  /** The Manila day of this event, as it stands now. */
  EmailDay of(Notification event) {
    var day = event.at.atZone(Manila.ZONE).toLocalDate();
    var counts =
        (Object[])
            Notification.getEntityManager()
                .createNativeQuery(COUNTS)
                .setParameter("resellerId", event.resellerId)
                .setParameter("event", event.id)
                .setParameter("tenant", event.tenantId)
                .setParameter("from", day.atStartOfDay(Manila.ZONE).toInstant())
                .setParameter("to", day.plusDays(1).atStartOfDay(Manila.ZONE).toInstant())
                .getSingleResult();
    return new EmailDay((long) counts[0], (long) counts[1], (long) counts[2]);
  }
}
