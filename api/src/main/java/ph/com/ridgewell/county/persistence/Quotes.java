package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Manila;
import ph.com.ridgewell.county.domain.QuoteRules;
import ph.com.ridgewell.county.domain.QuoteRules.Actor;
import ph.com.ridgewell.county.domain.QuoteRules.Status;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.ResellerStatus;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Wire;

/**
 * Quotes (build plan §3). The owner creates a quote for one reseller and sends it; the reseller
 * sees it on their order link, and answers it in {@link QuoteAnswers}.
 *
 * <p>Locks follow ADR 0013 and ADR 0015. Create: reseller (share), business, products by
 * ascending id; the quote it inserts is not a lock target. Create resolves the caller by ids
 * only ({@link Tenants#caller}), so the business is first read under its lock and the quote number
 * and the counters written back are the committed ones. Send and cancel lock only the quote.
 */
@ApplicationScoped
public class Quotes {
  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject DeliverySchedule schedule;
  @Inject Orders orders;
  @Inject Pricing pricing;
  @Inject ResellerLinks links;
  @Inject Tenants tenants;

  /** The business day of an instant: expiry is judged on Manila calendar days. */
  static LocalDate today(Instant now) {
    return now.atZone(Manila.ZONE).toLocalDate();
  }

  private LocalDate today() {
    return today(Times.now(clock));
  }

  /** The status a reader sees on {@code today}, with expiry applied. */
  static Status status(Quote q, LocalDate today) {
    return QuoteRules.effective(
        Wire.parse(Status.class, q.status), q.expiresOn, today);
  }

  private static Quote quote(long tenant, long id, Long reseller, LockModeType lock) {
    return Quote.inTenant(tenant, id, reseller, lock)
        .orElseThrow(Refusal::notFound);
  }

  /** A quote on a reseller's link: theirs, and sent at some point. Drafts are not visible. */
  static Quote visible(Reseller reseller, long id, LockModeType lock) {
    var q = quote(reseller.tenantId, id, reseller.id, lock);
    if (q.sentAt == null) throw Refusal.notFound();
    return q;
  }

  static void move(Quote q, Status target, Actor actor, LocalDate today) {
    Status current = status(q, today);
    try {
      QuoteRules.transition(current, target, actor);
    } catch (IllegalArgumentException e) {
      throw Refusal.conflict("Quote is now " + current.wire());
    }
  }

  @Transactional
  public Results.Quote create(
      String subject,
      long resellerId,
      List<Requests.Line> submitted,
      String note,
      LocalDate expiresOn) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    // The share lock keeps the reseller's tier fixed while the lines are priced.
    var reseller =
        Reseller.inTenant(tenant, resellerId, PESSIMISTIC_READ)
            .orElseThrow(Refusal::notFound);
    if (reseller.status.equals(ResellerStatus.BLOCKED.wire()))
      throw Refusal.field("resellerId", "This reseller is blocked");
    // The business lock allocates the quote number without gaps.
    Business business = Business.findById(tenant, PESSIMISTIC_WRITE);
    // The time is read after the reseller and business locks: a request that waited acts when it
    // got them. The expiry is checked before the lines are priced, as before.
    Instant now = Times.now(clock);
    LocalDate today = today(now);
    if (expiresOn.isBefore(today))
      throw Refusal.field("expiresOn", "Choose today or a later day");
    var priced = pricing.price(reseller, submitted);
    var q = new Quote();
    q.tenantId = tenant;
    q.resellerId = reseller.id;
    q.number = business.nextQuoteNumber++;
    q.createdAt = now;
    q.expiresOn = expiresOn;
    q.deliveryDate =
        schedule.of(branches.of(reseller), reseller, now).dateFor(now, Manila.ZONE);
    q.total = priced.total();
    q.note = note == null ? "" : note;
    q.persist();
    List<QuoteLine> lines = new ArrayList<>();
    for (var p : priced.lines()) {
      var line = LineCapture.quoted(q, p);
      line.persist();
      lines.add(line);
    }
    Quote.flush();
    record(caller, now, Audit.Action.QUOTE_CREATED, q);
    return view(q, lines, today);
  }

  @Transactional
  public Results.Quote get(String subject, long id) {
    return view(quote(tenants.of(subject).id, id, null, NONE), today());
  }

  @Transactional
  public Results.Quote send(String subject, long id) {
    var caller = tenants.caller(subject);
    var q = quote(caller.tenantId(), id, null, PESSIMISTIC_WRITE);
    Instant now = Times.now(clock);
    LocalDate today = today(now);
    move(q, Status.SENT, Actor.OWNER, today);
    // A draft past its last day would arrive already expired.
    if (q.expiresOn.isBefore(today))
      throw Refusal.conflict("Quote expired on " + q.expiresOn + "; create a new one");
    q.status = Status.SENT.wire();
    q.sentAt = now;
    Quote.flush();
    record(caller, now, Audit.Action.QUOTE_SENT, q);
    return view(q, today);
  }

  @Transactional
  public Results.Quote cancel(String subject, long id) {
    var caller = tenants.caller(subject);
    var q = quote(caller.tenantId(), id, null, PESSIMISTIC_WRITE);
    Instant now = Times.now(clock);
    LocalDate today = today(now);
    move(q, Status.CANCELLED, Actor.OWNER, today);
    q.status = Status.CANCELLED.wire();
    q.cancelledAt = now;
    Quote.flush();
    record(caller, now, Audit.Action.QUOTE_CANCELLED, q);
    return view(q, today);
  }

  /** The business's act on a quote, by the caller, at the time read after its locks. */
  private void record(Caller caller, Instant at, Audit.Action action, Quote q) {
    auditLog.record(caller, at, action, Audit.Target.quote(q.id), List.of());
  }

  /** Sent quotes the reseller can still accept, newest first. */
  @Transactional
  public List<Results.QuoteSummary> open(String token) {
    LocalDate today = today();
    var reseller = links.resolve(token, NONE);
    return Quote.<Quote>list(
            "tenantId = ?1 and resellerId = ?2 and status = ?3 and expiresOn >= ?4",
            Sort.descending("number"),
            reseller.tenantId,
            reseller.id,
            Status.SENT.wire(),
            today)
        .stream()
        .map(q -> summary(q, reseller.name, today))
        .toList();
  }

  @Transactional
  public Results.Quote getPublic(String token, long id) {
    LocalDate today = today();
    var reseller = links.resolve(token, NONE);
    return view(visible(reseller, id, NONE), today);
  }

  static Results.QuoteSummary summary(Quote q, String resellerName, LocalDate today) {
    return new Results.QuoteSummary(
        q.id,
        q.number,
        q.resellerId,
        resellerName,
        q.createdAt,
        q.deliveryDate,
        q.expiresOn,
        status(q, today),
        q.total);
  }

  Results.Quote view(Quote q, LocalDate today) {
    return view(
        q,
        QuoteLine.list("tenantId = ?1 and quoteId = ?2", Sort.by("id"), q.tenantId, q.id),
        today);
  }

  private Results.Quote view(Quote q, List<QuoteLine> lines, LocalDate today) {
    return new Results.Quote(
        q.id,
        q.resellerId,
        orders.resellerNames(q.tenantId, List.of(q.resellerId)).get(q.resellerId),
        q.number,
        q.createdAt,
        q.deliveryDate,
        q.expiresOn,
        status(q, today),
        q.total,
        q.note,
        q.acceptedOrderId,
        q.sentAt,
        q.acceptedAt,
        q.declinedAt,
        q.cancelledAt,
        lines.stream()
            .map(
                l ->
                    new Results.QuoteLine(
                        l.sellingUnitId,
                        l.productId,
                        l.productName,
                        l.variantLabel,
                        l.unitName,
                        l.fractional,
                        l.quantity,
                        l.price,
                        l.total))
            .toList());
  }
}
