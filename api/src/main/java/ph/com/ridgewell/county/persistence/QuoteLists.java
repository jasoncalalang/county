package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import java.util.OptionalLong;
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
  private static final String SEARCH =
      " and (q.resellerId in (select r.id from Reseller r where r.tenantId = :tenant and "
          + Search.matches("r.name")
          + ")";
  private static final String OR_NUMBER = " or q.number = :number";
  private static final String AFTER = " and q.number < :keyNumber";
  private static final String ORDER = " order by q.number desc";

  /**
   * Highest number first: a page of those of one status, as read today, and of one reseller, if
   * given, and of the resellers whose name has the search text or the quote whose number it is,
   * if there is a search.
   */
  @Transactional
  public Results.Page<Results.QuoteSummary, Paging.QuoteKey> page(
      String subject, String status, String resellerId, Paging.Request<Paging.QuoteKey> request) {
    LocalDate today = Quotes.today(Times.now(clock));
    long tenant = tenants.of(subject).id;
    Long reseller = resellerId == null ? null : reseller(resellerId);
    Status wanted = status == null ? null : statusValue(status);
    var after = request.after();
    var search = request.search();
    // Written as the screen writes it: 7, Q7 or #Q7.
    OptionalLong number = search.map(text -> Paging.number(text, "#Q")).orElse(OptionalLong.empty());
    var query =
        Quote.getEntityManager()
            .createQuery(
                QUOTES
                    + (reseller != null ? OF_RESELLER : "")
                    + (wanted == null ? "" : statusCondition(wanted))
                    + (search.isPresent() ? SEARCH + (number.isPresent() ? OR_NUMBER : "") + ")" : "")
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
    Search.bind(query, search);
    number.ifPresent(n -> query.setParameter("number", n));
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

  /**
   * How many quotes each status has, as read today, in one grouped query: the sent quotes past
   * their last day are counted as expired.
   */
  @Transactional
  public Results.QuoteCounts counts(String subject) {
    LocalDate today = Quotes.today(Times.now(clock));
    var rows =
        Quote.getEntityManager()
            .createQuery(
                "select q.status, count(q), sum(case when q.expiresOn < :today then 1 else 0 end)"
                    + " from Quote q where q.tenantId = :tenant group by q.status",
                Object[].class)
            .setParameter("today", today)
            .setParameter("tenant", tenants.of(subject).id)
            .getResultList();
    Map<Status, Long> counts = new EnumMap<>(Status.class);
    for (Object[] row : rows) {
      var status = Wire.parse(Status.class, (String) row[0]);
      long all = (Long) row[1];
      long pastTheirDay = (Long) row[2];
      if (status == Status.SENT) {
        counts.merge(Status.SENT, all - pastTheirDay, Long::sum);
        counts.merge(Status.EXPIRED, pastTheirDay, Long::sum);
      } else counts.merge(status, all, Long::sum);
    }
    return new Results.QuoteCounts(
        counts.getOrDefault(Status.DRAFT, 0L),
        counts.getOrDefault(Status.SENT, 0L),
        counts.getOrDefault(Status.ACCEPTED, 0L),
        counts.getOrDefault(Status.DECLINED, 0L),
        counts.getOrDefault(Status.EXPIRED, 0L),
        counts.getOrDefault(Status.CANCELLED, 0L));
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
