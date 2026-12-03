package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.LocalDate;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.QuoteRules.Status;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Wire;

/**
 * The owner's quote list: a page of quote summaries, newest first, with the reseller's name. A
 * quote's status is read at the injected clock's day, so a sent quote past its last day is
 * expired. The tenant comes from the verified subject.
 */
@ApplicationScoped
public class QuoteLists {
  @Inject Clock clock;
  @Inject Orders orders;
  @Inject Tenants tenants;

  private static final String QUOTES = "select q from Quote q where q.tenantId = :tenant";
  private static final String OF_RESELLER = " and q.resellerId = :resellerId";
  private static final String WITH_STATUS = " and q.status = :status";
  // Expiry is read, not stored: a sent quote past its last day is expired.
  private static final String STILL_SENT = " and q.status = :status and q.expiresOn >= :today";
  private static final String EXPIRED =
      " and (q.status = :status or q.status = :sentStatus and q.expiresOn < :today)";
  private static final String AFTER = " and q.number < :keyNumber";
  private static final String ORDER = " order by q.number desc";

  /**
   * Highest number first: a page of those of one status, as read today, and of one reseller, if
   * given.
   */
  @Transactional
  public Results.Page<Results.QuoteSummary, Paging.QuoteKey> page(
      String subject, String status, String resellerId, Paging.Request<Paging.QuoteKey> request) {
    LocalDate today = Quotes.today(Times.now(clock));
    long tenant = tenants.of(subject).id;
    Long reseller = resellerId == null ? null : reseller(resellerId);
    Status wanted = status == null ? null : statusValue(status);
    var after = request.after();
    var query =
        Quote.getEntityManager()
            .createQuery(
                QUOTES
                    + (reseller != null ? OF_RESELLER : "")
                    + (wanted == null ? "" : statusCondition(wanted))
                    + (after.isPresent() ? AFTER : "")
                    + ORDER,
                Quote.class)
            .setParameter("tenant", tenant)
            .setMaxResults(request.limit() + 1);
    if (reseller != null) query.setParameter("resellerId", reseller);
    if (wanted != null) {
      query.setParameter("status", wanted.wire());
      if (wanted == Status.EXPIRED) query.setParameter("sentStatus", Status.SENT.wire());
      if (wanted == Status.SENT || wanted == Status.EXPIRED) query.setParameter("today", today);
    }
    after.ifPresent(key -> query.setParameter("keyNumber", key.number()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> {
          var names =
              orders.resellerNames(tenant, page.stream().map(q -> q.resellerId).toList());
          return page.stream().map(q -> Quotes.summary(q, names.get(q.resellerId), today)).toList();
        },
        last -> new Paging.QuoteKey(last.number));
  }

  private static String statusCondition(Status wanted) {
    return switch (wanted) {
      case SENT -> STILL_SENT;
      case EXPIRED -> EXPIRED;
      default -> WITH_STATUS;
    };
  }

  private static long reseller(String value) {
    try {
      return Long.parseLong(value);
    } catch (NumberFormatException e) {
      throw Refusal.field("resellerId", "Enter a reseller id");
    }
  }

  private static Status statusValue(String value) {
    return Wire.exact(Status.class, value)
        .orElseThrow(
            () ->
                Refusal.field(
                    "status", "Use draft, sent, accepted, declined, expired or cancelled"));
  }
}
