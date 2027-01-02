package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.SmsRecords;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.domain.Wire;

/** The texts of a business, for its owner to see what was sent and what was not (ADR 0028). */
@ApplicationScoped
public class SmsLists {
  /** The reseller and the order are of the text's own business. */
  private static final String SHOWN =
      "select s, o.number, r.name from SmsMessage s"
          + " join SalesOrder o on o.tenantId = s.tenantId and o.id = s.orderId"
          + " join Reseller r on r.tenantId = s.tenantId and r.id = s.resellerId"
          + " where s.tenantId = :tenant and s.id < :before order by s.id desc";

  @Inject Tenants tenants;

  /** A page of them, newest first. */
  @Transactional
  public Results.Page<SmsRecords.Message, Paging.SmsKey> page(
      String subject, Paging.Request<Paging.SmsKey> request) {
    var read =
        SmsMessage.getEntityManager()
            .createQuery(SHOWN, Object[].class)
            .setParameter("tenant", tenants.caller(subject).tenantId())
            .setParameter("before", request.after().map(Paging.SmsKey::id).orElse(Long.MAX_VALUE))
            .setMaxResults(request.limit() + 1)
            .getResultList();
    return Paging.page(
        read,
        request.limit(),
        page -> page.stream().map(SmsLists::message).toList(),
        last -> new Paging.SmsKey(((SmsMessage) last[0]).id));
  }

  private static SmsRecords.Message message(Object[] row) {
    var of = (SmsMessage) row[0];
    return new SmsRecords.Message(
        of.id,
        Wire.parse(SmsRules.Kind.class, of.kind),
        Wire.parse(SmsRules.State.class, of.state),
        of.reason == null ? null : Wire.parse(SmsRules.Reason.class, of.reason),
        of.at,
        of.orderId,
        (Long) row[1],
        of.resellerId,
        (String) row[2]);
  }
}
