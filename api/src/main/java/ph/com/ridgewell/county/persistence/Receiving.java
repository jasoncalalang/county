package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * Receives what was ordered (plan PI14). Lock order: the products of what came, shared, by
 * ascending id, then the purchase order, then the levels of what is tracked, by ascending id.
 */
@ApplicationScoped
public class Receiving {
  /** A purchase order and what came of it by now, for a replay with nothing received again. */
  public record Outcome(boolean replay, Purchases.Receiving order) {}

  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject StockLots lots;
  @Inject Tenants tenants;

  /** What came of a line, checked but for its lot; {@code at} is where the request says so. */
  private record Came(
      String at, OrderedGoods goods, BigDecimal quantity, LotRules.Identity typed) {}

  /**
   * Writes down what came for an ordered purchase order, and adds what is tracked of it to what is
   * on hand; the last of it closes the purchase order. The key is read under the purchase order's
   * lock and before every refusal but the 404 of one that is not there, so a replay is answered
   * whatever became of it since.
   */
  @Transactional
  public Outcome receive(String subject, long id, Purchases.Arrival input) {
    var caller = tenants.caller(subject);
    OrderedGoods.hold(
        caller.tenantId(), id, input.lines().stream().map(line -> line.lineId()).toList());
    var order = PurchaseOrders.held(caller, id);
    if (ReceivingReplays.received(order, input))
      return new Outcome(true, ReceivingLists.shown(order));
    PurchaseOrders.moved(order, status -> PurchaseRules.received(status, false));
    var ordered = ordered(order, input.lines());
    checkShown(order, input.lines());
    var came = came(ordered, input.lines());
    var held = tracked(order.tenantId, came);
    // Read after the last lock: a request that waited acts when it got it.
    Instant at = Times.now(clock);
    var receipt = receipt(caller, order, input, at);
    for (var each : came) {
      var lot = lot(each, Quotes.today(at));
      line(receipt, each).persist();
      var level = held.get(each.goods().line().variantId);
      if (level != null) move(level, each, lot, receipt, caller);
    }
    var status =
        PurchaseOrders.moved(
            order, now -> PurchaseRules.received(now, ReceivingLists.complete(order)));
    if (status == PurchaseRules.Status.CLOSED) PurchaseOrders.end(order, status, caller, at);
    PurchaseReceipt.flush();
    return new Outcome(false, ReceivingLists.shown(order));
  }

  /** The lines of a purchase order by id; one of these that is not of it is not found. */
  private static Map<Long, OrderedGoods> ordered(
      PurchaseOrder order, List<Purchases.ArrivedLine> lines) {
    Map<Long, OrderedGoods> ordered =
        OrderedGoods.of(order).stream()
            .collect(Collectors.toMap(goods -> goods.line().id, Function.identity()));
    if (!lines.stream().allMatch(line -> ordered.containsKey(line.lineId())))
      throw Refusal.notFound();
    return ordered;
  }

  /**
   * Refuses a receipt made on figures that moved: goods that two people received at once would be
   * counted twice.
   */
  private static void checkShown(PurchaseOrder order, List<Purchases.ArrivedLine> lines) {
    var received = ReceivingLists.received(order.tenantId, List.of(order.id));
    for (var line : lines)
      if (received
              .getOrDefault(line.lineId(), BigDecimal.ZERO)
              .compareTo(line.expectedReceived())
          != 0) throw Refusal.conflict("Goods were received meanwhile");
  }

  /** What came, in the order sent. */
  private static List<Came> came(
      Map<Long, OrderedGoods> ordered, List<Purchases.ArrivedLine> lines) {
    List<Came> came = new ArrayList<>();
    for (int i = 0; i < lines.size(); i++) {
      var line = lines.get(i);
      String at = "lines[" + i + "].";
      var goods = ordered.get(line.lineId());
      if (lines.subList(0, i).stream()
          .anyMatch(
              other -> other.lineId() == line.lineId() && other.lot().sameAs(line.lot())))
        throw Refusal.field(at + "lineId", "This item and lot are already on another line");
      came.add(
          new Came(
              at,
              goods,
              within(
                  at + "baseQuantity",
                  () -> StockRules.quantity(line.baseQuantity(), goods.fractional())),
              line.lot()));
    }
    return came;
  }

  /**
   * The lot what came is in, for a product with lots; one without may be told of none. {@code
   * LotRules} calls the code of a lot {@code code}: a line calls it {@code lotCode}.
   */
  private static Optional<LotRules.Identity> lot(Came came, LocalDate today) {
    var product = came.goods().product();
    var typed = came.typed();
    if (product.stockTracked && product.lotsTracked)
      try {
        return Optional.of(LotRules.identity(typed.code(), typed.expiresOn(), today));
      } catch (Refusal refused) {
        Map<String, String> errors = new HashMap<>();
        refused
            .errors()
            .forEach(
                (field, message) ->
                    errors.put(came.at() + (field.equals("code") ? "lotCode" : field), message));
        throw Refusal.fields(errors);
      }
    if (typed.isNone()) return Optional.empty();
    Map<String, String> errors = new HashMap<>();
    if (!typed.code().isEmpty()) errors.put(came.at() + "lotCode", Production.NO_LOTS);
    if (typed.expiresOn() != null) errors.put(came.at() + "expiresOn", Production.NO_LOTS);
    throw Refusal.fields(errors);
  }

  /**
   * The levels of what came that is tracked, by variant, held together: by ascending id, as a
   * delivery does.
   */
  private Map<Long, StockLevel> tracked(long tenant, List<Came> came) {
    return levels
        .held(
            tenant,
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

  private static PurchaseReceiptLine line(PurchaseReceipt receipt, Came came) {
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
      Came came,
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
