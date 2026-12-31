package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.StockTransfers;
import ph.com.ridgewell.county.domain.TransferRules;
import ph.com.ridgewell.county.domain.TransferRules.Bucket;
import ph.com.ridgewell.county.persistence.StockLevels.Change;
import ph.com.ridgewell.county.persistence.StockLevels.Place;

/**
 * Moves goods from one branch to another in one step (ADR 0024, Decision 6). Lock order: the
 * products of what goes, shared, by ascending id, then the levels of their variants at both
 * branches, whichever way it goes.
 */
@ApplicationScoped
public class Transfers {
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject TransferLists lists;
  @Inject StockLots lots;
  @Inject StockMoves moves;
  @Inject Tenants tenants;

  /** A line of a request, of goods in no lot, null then, or of one: {@code at} is where it is. */
  private record Named(String at, long variantId, Long lotId, BigDecimal quantity) {}

  /** So much of what a level holds, in no lot, null then, or in one, to go to another level. */
  private record Going(StockLevel from, StockLot lot, StockLevel to, BigDecimal quantity) {}

  /** Takes each line from the one branch and adds it to the other: all of them or none. */
  @Transactional
  public StockTransfers.Transfer make(String subject, StockTransfers.Request input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    long from = branches.inTenant(tenant, input.fromBranchId());
    long to = branches.inTenant(tenant, input.toBranchId());
    var lines = named(tenant, input);
    var products =
        Product.sharedOf(tenant, lines.stream().map(Named::variantId).toList());
    var held =
        levels.held(tenant, List.of(from, to), products.keySet()).stream()
            .collect(Collectors.toMap(Place::of, Function.identity()));
    branches.checkOpen(tenant, from);
    branches.checkOpen(tenant, to);
    var going =
        lines.stream()
            .map(
                line ->
                    going(
                        line,
                        products.get(line.variantId()),
                        held.get(new Place(line.variantId(), from)),
                        held.get(new Place(line.variantId(), to))))
            .toList();
    Instant at = Times.now(clock);
    var transfer = transfer(caller, input, at);
    going.forEach(each -> move(each, transfer, caller, at));
    return lists.of(transfer);
  }

  /** The lines in the order they were sent, those of lots last; a lot is not loaded before its level. */
  private List<Named> named(long tenant, StockTransfers.Request input) {
    List<Named> named = new ArrayList<>();
    for (var line : input.lines())
      named.add(
          new Named("lines[" + named.size() + "]", line.variantId(), null, line.quantity()));
    for (int i = 0; i < input.lotLines().size(); i++) {
      var line = input.lotLines().get(i);
      var place = lots.placeOf(tenant, line.lotId()).orElseThrow(Refusal::notFound);
      named.add(
          new Named("lotLines[" + i + "]", place.variantId(), line.lotId(), line.quantity()));
    }
    return named;
  }

  private Going going(Named line, Product product, StockLevel from, StockLevel to) {
    StockMoves.checkTracked(product);
    StockLot lot = line.lotId() == null ? null : StockLot.findById(line.lotId());
    var quantity =
        within(
            line.at() + ".quantity",
            () ->
                TransferRules.taken(
                    line.quantity(),
                    moves.fractional(product),
                    lot == null ? Bucket.ON_HAND : Bucket.LOT,
                    lot == null ? from.onHand : lot.onHand));
    return new Going(from, lot, to, quantity);
  }

  /** Goods in a lot enter the one of the same code and expiry, made when there is none. */
  private void move(Going going, StockTransfer transfer, Caller caller, Instant at) {
    var sent = Change.sent(going.quantity(), transfer.id);
    var arrived = Change.arrived(going.quantity(), transfer.id);
    var lot = going.lot();
    if (lot == null) {
      levels.move(going.from(), sent, caller, at);
      levels.move(going.to(), arrived, caller, at);
      return;
    }
    levels.moveLot(going.from(), lot, sent, caller, at);
    var identity = new LotRules.Identity(lot.code, lot.expiresOn);
    levels.moveLot(going.to(), lots.named(going.to(), identity, at), arrived, caller, at);
  }

  private static StockTransfer transfer(
      Caller caller, StockTransfers.Request input, Instant at) {
    var transfer = new StockTransfer();
    transfer.tenantId = caller.tenantId();
    transfer.fromBranchId = input.fromBranchId();
    transfer.toBranchId = input.toBranchId();
    transfer.note = input.note() == null ? "" : input.note().trim();
    transfer.actorUserId = caller.userId();
    transfer.at = at;
    transfer.idempotencyKey = input.idempotencyKey();
    transfer.persist();
    return transfer;
  }
}
