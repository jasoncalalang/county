package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Manila;
import ph.com.ridgewell.county.domain.QuoteRules.Actor;
import ph.com.ridgewell.county.domain.QuoteRules.Status;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.ResellerStatus;
import ph.com.ridgewell.county.domain.Results;

/**
 * A reseller's answer to a quote on their order link: they accept it, which places an order at the
 * quoted prices, or decline it.
 *
 * <p>Locks follow ADR 0013 and ADR 0015. Accept: reseller, business, then the
 * quote, then the stock levels of its variants (ADR 0023); the order it inserts is not a lock
 * target. It takes no lock on a product itself, because the quote's captured prices are the order's
 * prices; the order lines it inserts take a key-share lock on their products through the foreign
 * key while it holds the levels, which {@code FOR NO KEY UPDATE} does not conflict with ({@code
 * api/README.md}, lock target 5). Decline locks only the quote.
 */
@ApplicationScoped
public class QuoteAnswers {
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject DeliverySchedule schedule;
  @Inject Notices notices;
  @Inject Orders orders;
  @Inject Quotes quotes;
  @Inject ResellerLinks links;
  @Inject StockGate stock;

  public record Acceptance(boolean replay, Results.Order order) {}

  @Transactional
  public Results.Quote decline(String token, long id) {
    var reseller = links.resolve(token, NONE);
    var q = Quotes.visible(reseller, id, PESSIMISTIC_WRITE);
    Instant now = Times.now(clock);
    LocalDate today = Quotes.today(now);
    Quotes.move(q, Status.DECLINED, Actor.RESELLER, today);
    q.status = Status.DECLINED.wire();
    q.declinedAt = now;
    notices.declined(q, reseller);
    Quote.flush();
    return quotes.view(q, today);
  }

  /**
   * Places an order from a sent quote at the quote's captured prices. Unlike placing an order, it
   * does not read today's prices and does not refuse a product deactivated since the quote was
   * created: the quote is the offer the reseller accepted. It does refuse more than is available of
   * a tracked product, as placing does. Accepting again, with any key, returns the order the quote
   * produced.
   */
  @Transactional
  public Acceptance accept(String token, long id, UUID idempotencyKey) {
    // Accepting marks the reseller as having ordered, as placing does: hence the write lock.
    var reseller = links.resolve(token, PESSIMISTIC_WRITE);
    // Serializes order numbering and the idempotency check for this business.
    Business business = Business.findById(reseller.tenantId, PESSIMISTIC_WRITE);
    var q = Quotes.visible(reseller, id, PESSIMISTIC_WRITE);
    var keyed =
        SalesOrder.<SalesOrder>find(
                "tenantId = ?1 and idempotencyKey = ?2",
                reseller.tenantId,
                idempotencyKey)
            .singleResultOptional();
    // A key already spent on another order must not reveal or replay that order here.
    if (keyed.isPresent() && !keyed.get().id.equals(q.acceptedOrderId))
      throw Refusal.conflict("Idempotency key already used");
    if (q.acceptedOrderId != null)
      return new Acceptance(
          true, orders.resellerView(SalesOrder.<SalesOrder>findById(q.acceptedOrderId)));
    List<QuoteLine> quoted =
        QuoteLine.list("tenantId = ?1 and quoteId = ?2", Sort.by("id"), q.tenantId, q.id);
    var held = stock.hold(reseller, quoted);
    // Read after the locks and the replay return: a request that waited acts when it got them.
    Instant now = Times.now(clock);
    LocalDate today = Quotes.today(now);
    Quotes.move(q, Status.ACCEPTED, Actor.RESELLER, today);
    stock.check(held, today);
    var order = new SalesOrder();
    order.tenantId = reseller.tenantId;
    order.branchId = reseller.branchId;
    order.resellerId = reseller.id;
    order.number = business.nextOrderNumber++;
    order.placedAt = now;
    // Computed at acceptance, as for any order placed now, so a quote accepted after the cut-off
    // never promises a date the kitchen can no longer meet. The quote's own delivery date stays as
    // the estimate it showed (build plan §3.6).
    order.deliveryDate =
        schedule.of(branches.of(reseller), reseller, now).dateFor(now, Manila.ZONE);
    order.total = q.total;
    order.note = "";
    order.idempotencyKey = idempotencyKey;
    order.persist();
    List<OrderLine> lines = new ArrayList<>();
    for (var l : quoted) {
      var line = LineCapture.accepted(order, l);
      line.persist();
      lines.add(line);
    }
    q.status = Status.ACCEPTED.wire();
    q.acceptedAt = now;
    q.acceptedOrderId = order.id;
    reseller.hasOrdered = true;
    reseller.status = ResellerStatus.ACTIVE.wire();
    notices.accepted(q, order);
    SalesOrder.flush();
    return new Acceptance(false, orders.view(order, lines));
  }
}
