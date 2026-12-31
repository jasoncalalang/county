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
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.StockTransfers;
import ph.com.ridgewell.county.domain.TransferRules;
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
  @Inject StockMoves moves;
  @Inject Tenants tenants;

  /** So much of what a level holds, to go to another. */
  private record Going(StockLevel from, StockLevel to, BigDecimal quantity) {}

  /** Takes each line from the one branch and adds it to the other: all of them or none. */
  @Transactional
  public StockTransfers.Transfer make(String subject, StockTransfers.Request input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    long from = branches.inTenant(tenant, input.fromBranchId());
    long to = branches.inTenant(tenant, input.toBranchId());
    var products =
        Product.sharedOf(
            tenant, input.lines().stream().map(StockTransfers.Line::variantId).toList());
    var held =
        levels.held(tenant, List.of(from, to), products.keySet()).stream()
            .collect(Collectors.toMap(Place::of, Function.identity()));
    branches.checkOpen(tenant, from);
    branches.checkOpen(tenant, to);
    var going = going(input, products, held);
    Instant at = Times.now(clock);
    var transfer = transfer(caller, input, at);
    for (var each : going) {
      levels.move(each.from(), Change.sent(each.quantity(), transfer.id), caller, at);
      levels.move(each.to(), Change.arrived(each.quantity(), transfer.id), caller, at);
    }
    return lists.of(transfer);
  }

  private List<Going> going(
      StockTransfers.Request input, Map<Long, Product> products, Map<Place, StockLevel> held) {
    List<Going> going = new ArrayList<>();
    for (int i = 0; i < input.lines().size(); i++) {
      var line = input.lines().get(i);
      var product = products.get(line.variantId());
      StockMoves.checkTracked(product);
      var from = held.get(new Place(line.variantId(), input.fromBranchId()));
      going.add(
          new Going(
              from,
              held.get(new Place(line.variantId(), input.toBranchId())),
              within(
                  "lines[" + i + "].quantity",
                  () ->
                      TransferRules.taken(
                          line.quantity(),
                          moves.fractional(product),
                          TransferRules.Bucket.ON_HAND,
                          from.onHand))));
    }
    return going;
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
