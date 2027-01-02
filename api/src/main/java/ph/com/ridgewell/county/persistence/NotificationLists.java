package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import ph.com.ridgewell.county.domain.NotificationRecords;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.domain.NotificationRules.Kind;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Wire;

/** What a member is told of (ADR 0028): the same for every member, but for what each has read. */
@ApplicationScoped
public class NotificationLists {
  /** The reseller, the order and the quote are of the notification's own business. */
  private static final String SHOWN =
      "select n, r.name, o.number, q.number, n.id > coalesce(m.readTo, 0) from Notification n"
          + " join Reseller r on r.tenantId = n.tenantId and r.id = n.resellerId"
          + " left join SalesOrder o on o.tenantId = n.tenantId and o.id = n.orderId"
          + " left join Quote q on q.tenantId = n.tenantId and q.id = n.quoteId"
          + " left join NotificationRead m on m.tenantId = n.tenantId and m.userId = :user"
          + " where n.tenantId = :tenant and n.at >= :since and n.id < :before"
          + " order by n.id desc";

  private static final String UNREAD =
      "select count(*) from (select n.id as id from Notification n"
          + " left join NotificationRead m on m.tenantId = n.tenantId and m.userId = :user"
          + " where n.tenantId = :tenant and n.at >= :since and n.id > coalesce(m.readTo, 0)"
          + " order by n.id desc limit :most) u";

  @Inject Clock clock;
  @Inject Tenants tenants;

  /** A page of what happened in the days a list goes back, newest first. */
  @Transactional
  public Results.Page<NotificationRecords.Notification, Paging.NotificationKey> page(
      String subject, Paging.Request<Paging.NotificationKey> request) {
    var caller = tenants.caller(subject);
    var read =
        Notification.getEntityManager()
            .createQuery(SHOWN, Object[].class)
            .setParameter("tenant", caller.tenantId())
            .setParameter("user", caller.userId())
            .setParameter("since", NotificationRules.shownSince(Times.now(clock)))
            .setParameter(
                "before", request.after().map(Paging.NotificationKey::id).orElse(Long.MAX_VALUE))
            .setMaxResults(request.limit() + 1)
            .getResultList();
    return Paging.page(
        read,
        request.limit(),
        page -> page.stream().map(NotificationLists::notification).toList(),
        last -> new Paging.NotificationKey(((Notification) last[0]).id));
  }

  /** How much a list shows the caller as unread. */
  @Transactional
  public NotificationRecords.Unread unread(String subject) {
    var caller = tenants.caller(subject);
    return new NotificationRecords.Unread(
        Notification.getEntityManager()
            .createQuery(UNREAD, Long.class)
            .setParameter("tenant", caller.tenantId())
            .setParameter("user", caller.userId())
            .setParameter("since", NotificationRules.shownSince(Times.now(clock)))
            .setParameter("most", NotificationRules.UNREAD_MOST)
            .getSingleResult());
  }

  private static NotificationRecords.Notification notification(Object[] row) {
    var of = (Notification) row[0];
    return new NotificationRecords.Notification(
        of.id,
        Wire.parse(Kind.class, of.kind),
        of.at,
        of.orderId,
        (Long) row[2],
        of.quoteId,
        (Long) row[3],
        of.resellerId,
        (String) row[1],
        of.branchId,
        (Boolean) row[4]);
  }
}
