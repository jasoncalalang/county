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
import ph.com.ridgewell.county.api.*;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.QuoteRules;
import ph.com.ridgewell.county.domain.QuoteRules.Actor;
import ph.com.ridgewell.county.domain.QuoteRules.Status;
import ph.com.ridgewell.county.domain.ResellerStatus;

/**
 * Quotes (build plan §3). The owner creates a quote for one reseller and sends it; the reseller
 * sees it on their order link and accepts it, which places an order at the quoted prices, or
 * declines it.
 *
 * <p>Locks follow ADR 0013 and ADR 0015. Create: reseller (share), business, products by
 * ascending id; the quote it inserts is not a lock target. Accept: reseller, business, then the
 * quote; the order it inserts is not a lock target, and it reads no product, because the quote's
 * captured prices are the order's prices. Send, cancel and decline lock only the quote.
 */
@ApplicationScoped
public class Quotes {
  @Inject Clock clock;
  @Inject Orders orders;
  @Inject Pricing pricing;
  @Inject ResellerLinks links;
  @Inject Tenants tenants;

  public record Acceptance(boolean replay, Results.Order order) {}

  /** The business day of an instant: expiry is judged on Manila calendar days. */
  private static LocalDate today(Instant now) {
    return now.atZone(Orders.ZONE).toLocalDate();
  }

  private LocalDate today() {
    return today(Times.now(clock));
  }

  /** The status a reader sees on {@code today}, with expiry applied. */
  static Status status(Quote q, LocalDate today) {
    return QuoteRules.effective(
        Status.valueOf(q.status.toUpperCase(Locale.ROOT)), q.expiresOn, today);
  }

  private static Quote quote(long tenant, long id, Long reseller, LockModeType lock) {
    return Quote.inTenant(tenant, id, reseller, lock)
        .orElseThrow(() -> Refusal.notFound());
  }

  /** A quote on a reseller's link: theirs, and sent at some point. Drafts are not visible. */
  private static Quote visible(Reseller reseller, long id, LockModeType lock) {
    var q = quote(reseller.tenantId, id, reseller.id, lock);
    if (q.sentAt == null) throw Refusal.notFound();
    return q;
  }

  private static void move(Quote q, Status target, Actor actor, LocalDate today) {
    Status current = status(q, today);
    try {
      QuoteRules.transition(current, target, actor);
    } catch (IllegalArgumentException e) {
      throw Refusal.conflict("Quote is now " + current.wire());
    }
  }

  @Transactional
  public Views.Quote create(String subject, Inputs.Quote input) {
    long tenant = tenants.of(subject).id;
    // The share lock keeps the reseller's tier fixed while the lines are priced.
    var reseller =
        Reseller.inTenant(tenant, input.resellerId(), PESSIMISTIC_READ)
            .orElseThrow(() -> Refusal.notFound());
    if (reseller.status.equals(ResellerStatus.BLOCKED.wire()))
      throw Refusal.field("resellerId", "This reseller is blocked");
    // The business lock allocates the quote number without gaps.
    Business business = Business.findById(tenant, PESSIMISTIC_WRITE);
    // The time is read after the reseller and business locks: a request that waited acts when it
    // got them. The expiry is checked before the lines are priced, as before.
    Instant now = Times.now(clock);
    LocalDate today = today(now);
    if (input.expiresOn().isBefore(today))
      throw Refusal.field("expiresOn", "Choose today or a later day");
    var priced = pricing.price(reseller, input.requestedLines());
    var q = new Quote();
    q.tenantId = tenant;
    q.resellerId = reseller.id;
    q.number = business.nextQuoteNumber++;
    q.createdAt = now;
    q.expiresOn = input.expiresOn();
    q.deliveryDate = Orders.delivery(business, now);
    q.total = priced.total();
    q.note = input.note() == null ? "" : input.note();
    q.persist();
    List<QuoteLine> lines = new ArrayList<>();
    for (var p : priced.lines()) {
      var line = new QuoteLine();
      line.tenantId = tenant;
      line.quoteId = q.id;
      line.productId = p.product().id;
      line.productName = p.product().name;
      line.unit = p.product().unit;
      line.quantity = p.quantity();
      line.price = p.price();
      line.total = p.total();
      line.persist();
      lines.add(line);
    }
    Quote.flush();
    return view(q, lines, today);
  }

  @Transactional
  public Views.Quote get(String subject, long id) {
    return view(quote(tenants.of(subject).id, id, null, NONE), today());
  }

  @Transactional
  public List<Views.QuoteSummary> list(String subject, String status, String resellerId) {
    LocalDate today = today();
    long tenant = tenants.of(subject).id;
    StringBuilder query = new StringBuilder("tenantId = :tenant");
    Map<String, Object> params = new HashMap<>();
    params.put("tenant", tenant);
    if (resellerId != null) {
      long reseller;
      try {
        reseller = Long.parseLong(resellerId);
      } catch (NumberFormatException e) {
        throw Refusal.field("resellerId", "Enter a reseller id");
      }
      query.append(" and resellerId = :reseller");
      params.put("reseller", reseller);
    }
    if (status != null) {
      Status wanted = statusValue(status);
      // Expiry is read, not stored: a sent quote past its last day is expired.
      params.put("status", wanted.wire());
      switch (wanted) {
        case SENT -> {
          query.append(" and status = :status and expiresOn >= :today");
          params.put("today", today);
        }
        case EXPIRED -> {
          query.append(" and (status = :status or status = :sentStatus and expiresOn < :today)");
          params.put("sentStatus", Status.SENT.wire());
          params.put("today", today);
        }
        default -> query.append(" and status = :status");
      }
    }
    List<Quote> found =
        Quote.<Quote>list(query.toString(), Sort.descending("number"), params);
    Map<Long, String> names =
        orders.resellerNames(tenant, found.stream().map(q -> q.resellerId).toList());
    return found.stream().map(q -> summary(q, names.get(q.resellerId), today)).toList();
  }

  private static Status statusValue(String value) {
    try {
      return Status.valueOf(value.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw Refusal.field("status", "Use draft, sent, accepted, declined, expired or cancelled");
    }
  }

  @Transactional
  public Views.Quote send(String subject, long id) {
    var q = quote(tenants.of(subject).id, id, null, PESSIMISTIC_WRITE);
    Instant now = Times.now(clock);
    LocalDate today = today(now);
    move(q, Status.SENT, Actor.OWNER, today);
    // A draft past its last day would arrive already expired.
    if (q.expiresOn.isBefore(today))
      throw Refusal.conflict("Quote expired on " + q.expiresOn + "; create a new one");
    q.status = Status.SENT.wire();
    q.sentAt = now;
    Quote.flush();
    return view(q, today);
  }

  @Transactional
  public Views.Quote cancel(String subject, long id) {
    var q = quote(tenants.of(subject).id, id, null, PESSIMISTIC_WRITE);
    Instant now = Times.now(clock);
    LocalDate today = today(now);
    move(q, Status.CANCELLED, Actor.OWNER, today);
    q.status = Status.CANCELLED.wire();
    q.cancelledAt = now;
    Quote.flush();
    return view(q, today);
  }

  /** Sent quotes the reseller can still accept, newest first. */
  @Transactional
  public List<Views.QuoteSummary> open(String token) {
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
  public Views.Quote getPublic(String token, long id) {
    LocalDate today = today();
    var reseller = links.resolve(token, NONE);
    return view(visible(reseller, id, NONE), today);
  }

  @Transactional
  public Views.Quote decline(String token, long id) {
    var reseller = links.resolve(token, NONE);
    var q = visible(reseller, id, PESSIMISTIC_WRITE);
    Instant now = Times.now(clock);
    LocalDate today = today(now);
    move(q, Status.DECLINED, Actor.RESELLER, today);
    q.status = Status.DECLINED.wire();
    q.declinedAt = now;
    Quote.flush();
    return view(q, today);
  }

  /**
   * Places an order from a sent quote at the quote's captured prices. Unlike placing an order, it
   * does not read today's prices and does not refuse a product deactivated since the quote was
   * created: the quote is the offer the reseller accepted. Accepting again, with any key, returns
   * the order the quote produced.
   */
  @Transactional
  public Acceptance accept(String token, long id, Inputs.AcceptQuote input) {
    // Accepting marks the reseller as having ordered, as placing does: hence the write lock.
    var reseller = links.resolve(token, PESSIMISTIC_WRITE);
    // Serializes order numbering and the idempotency check for this business.
    Business business = Business.findById(reseller.tenantId, PESSIMISTIC_WRITE);
    var q = visible(reseller, id, PESSIMISTIC_WRITE);
    var keyed =
        SalesOrder.<SalesOrder>find(
                "tenantId = ?1 and idempotencyKey = ?2",
                reseller.tenantId,
                input.idempotencyKey())
            .singleResultOptional();
    // A key already spent on another order must not reveal or replay that order here.
    if (keyed.isPresent() && !keyed.get().id.equals(q.acceptedOrderId))
      throw Refusal.conflict("Idempotency key already used");
    if (q.acceptedOrderId != null)
      return new Acceptance(
          true, orders.resellerView(SalesOrder.<SalesOrder>findById(q.acceptedOrderId)));
    // Read after the locks and the replay return: a request that waited acts when it got them.
    Instant now = Times.now(clock);
    LocalDate today = today(now);
    move(q, Status.ACCEPTED, Actor.RESELLER, today);
    List<QuoteLine> quoted =
        QuoteLine.list("tenantId = ?1 and quoteId = ?2", Sort.by("id"), q.tenantId, q.id);
    var order = new SalesOrder();
    order.tenantId = reseller.tenantId;
    order.resellerId = reseller.id;
    order.number = business.nextOrderNumber++;
    order.placedAt = now;
    // Computed at acceptance, as for any order placed now, so a quote accepted after the cut-off
    // never promises a date the kitchen can no longer meet. The quote's own delivery date stays as
    // the estimate it showed (build plan §3.6).
    order.deliveryDate = Orders.delivery(business, now);
    order.total = q.total;
    order.note = "";
    order.idempotencyKey = input.idempotencyKey();
    order.persist();
    List<OrderLine> lines = new ArrayList<>();
    for (var l : quoted) {
      var line = new OrderLine();
      line.tenantId = l.tenantId;
      line.orderId = order.id;
      line.productId = l.productId;
      line.productName = l.productName;
      line.unit = l.unit;
      line.quantity = l.quantity;
      line.price = l.price;
      line.total = l.total;
      line.persist();
      lines.add(line);
    }
    q.status = Status.ACCEPTED.wire();
    q.acceptedAt = now;
    q.acceptedOrderId = order.id;
    reseller.hasOrdered = true;
    reseller.status = ResellerStatus.ACTIVE.wire();
    SalesOrder.flush();
    return new Acceptance(false, orders.view(order, lines));
  }

  private static Views.QuoteSummary summary(Quote q, String resellerName, LocalDate today) {
    return new Views.QuoteSummary(
        q.id,
        q.number,
        q.resellerId,
        resellerName,
        Times.instant(q.createdAt),
        q.deliveryDate.toString(),
        q.expiresOn.toString(),
        status(q, today).wire(),
        q.total);
  }

  private Views.Quote view(Quote q, LocalDate today) {
    return view(
        q,
        QuoteLine.list("tenantId = ?1 and quoteId = ?2", Sort.by("id"), q.tenantId, q.id),
        today);
  }

  private Views.Quote view(Quote q, List<QuoteLine> lines, LocalDate today) {
    return new Views.Quote(
        q.id,
        q.resellerId,
        orders.resellerNames(q.tenantId, List.of(q.resellerId)).get(q.resellerId),
        q.number,
        Times.instant(q.createdAt),
        q.deliveryDate.toString(),
        q.expiresOn.toString(),
        status(q, today).wire(),
        q.total,
        q.note,
        q.acceptedOrderId,
        Times.instant(q.sentAt),
        Times.instant(q.acceptedAt),
        Times.instant(q.declinedAt),
        Times.instant(q.cancelledAt),
        lines.stream()
            .map(
                l ->
                    new Views.QuoteLine(
                        l.productId,
                        l.productName,
                        l.unit,
                        Quantity.wire(l.quantity),
                        l.price,
                        l.total))
            .toList());
  }
}
