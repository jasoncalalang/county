package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * Receives what was ordered (plan PI14). Lock order: the products of what came, shared, by
 * ascending id, then the purchase order, then the levels of what is tracked, by ascending id.
 */
@ApplicationScoped
public class Receiving {
  /** A purchase order and what came of it by now, for a replay with nothing received again. */
  public record Outcome(boolean replay, Purchases.Receiving order) {}

  @Inject Branches branches;
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject ReceivingLists lists;
  @Inject StockLots lots;
  @Inject OrderedLines ordered;
  @Inject PurchaseOrders orders;
  @Inject ReceivingReplays replays;
  @Inject Tenants tenants;

  /**
   * Writes down what came for an ordered purchase order, and adds what is tracked of it to what is
   * on hand; the last of it closes the purchase order. The key is read under the purchase order's
   * lock and before every refusal but the 404 of one that is not there, so a replay is answered
   * whatever became of it since.
   */
  @Transactional
  public Outcome receive(String subject, long id, Purchases.Arrival input) {
    var caller = tenants.caller(subject);
    ordered.hold(
        caller.tenantId(), id, input.lines().stream().map(line -> line.lineId()).toList());
    var order = orders.held(caller, id);
    if (replays.received(order, input)) return new Outcome(true, lists.shown(order));
    orders.moved(order, status -> PurchaseRules.received(status, false));
    var came =
        ReceivedGoods.of(
            ordered.of(order),
            lists.received(order.tenantId, List.of(order.id)),
            input.lines());
    var held = tracked(order.tenantId, came);
    // Read after the last lock: a request that waited acts when it got it.
    Instant at = Times.now(clock);
    var receipt = receipt(caller, order, input, at);
    for (var each : came) {
      var lot = each.lot(Quotes.today(at));
      line(receipt, each).persist();
      var level = held.get(each.goods().line().variantId);
      if (level != null) move(level, each, lot, receipt, caller);
    }
    var status =
        orders.moved(order, now -> PurchaseRules.received(now, lists.complete(order)));
    if (status == PurchaseRules.Status.CLOSED) orders.end(order, status, caller, at);
    PurchaseReceipt.flush();
    return new Outcome(false, lists.shown(order));
  }

  /**
   * The levels of what came that is tracked, by variant, held together: by ascending id, as a
   * delivery does.
   */
  private Map<Long, StockLevel> tracked(long tenant, List<ReceivedGoods> came) {
    return levels
        .held(
            tenant,
            branches.first(tenant).id,
            came.stream()
                .filter(each -> each.goods().product().stockTracked)
                .map(each -> each.goods().line().variantId)
                .toList())
        .stream()
        .collect(Collectors.toMap(level -> level.variantId, Function.identity()));
  }

  private static PurchaseReceipt receipt(
      Caller caller, PurchaseOrder order, Purchases.Arrival input, Instant at) {
    var receipt = new PurchaseReceipt();
    receipt.tenantId = order.tenantId;
    receipt.poId = order.id;
    receipt.reference = input.reference();
    receipt.actorUserId = caller.userId();
    receipt.at = at;
    receipt.idempotencyKey = input.idempotencyKey();
    receipt.persist();
    return receipt;
  }

  private static PurchaseReceiptLine line(PurchaseReceipt receipt, ReceivedGoods came) {
    var line = new PurchaseReceiptLine();
    line.tenantId = receipt.tenantId;
    line.receiptId = receipt.id;
    line.poLineId = came.goods().line().id;
    line.baseQuantity = came.quantity();
    line.lotCode = came.typed().code();
    line.expiresOn = came.typed().expiresOn();
    return line;
  }

  /**
   * Adds what came to a held level and to its lot, unless there would be more than may be on hand.
   */
  private void move(
      StockLevel level,
      ReceivedGoods came,
      Optional<LotRules.Identity> lot,
      PurchaseReceipt receipt,
      Caller caller) {
    within(
        came.at() + "baseQuantity",
        () -> StockRules.adjusted(level.onHand, StockRules.Reason.RECEIVED, came.quantity()));
    var change = StockLevels.Change.received(came.quantity(), receipt.id);
    if (lot.isPresent())
      levels.moveLot(level, lots.named(level, lot.get(), receipt.at), change, caller, receipt.at);
    else levels.move(level, change, caller, receipt.at);
  }
}
