package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.StockRules;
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
  @Inject TransferGoods goods;
  @Inject StockLevels levels;
  @Inject TransferLists lists;
  @Inject StockLots lots;
  @Inject TransferReplays replays;
  @Inject Tenants tenants;

  /** The transfer of a request, made now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, StockTransfers.Transfer transfer) {}

  /**
   * Takes each line from the one branch and adds it to the other: all of them or none. The key is
   * read under the levels and before every refusal that what is stored now can bring, so a replay
   * is answered with the transfer it made whatever became of the stock since.
   */
  @Transactional
  public Outcome make(String subject, StockTransfers.Request input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    long from = branches.inTenant(tenant, input.fromBranchId());
    long to = branches.inTenant(tenant, input.toBranchId());
    TransferRules.checkBranches(from, to);
    var lines = goods.lines(tenant, input);
    var products =
        Product.sharedOf(tenant, lines.stream().map(TransferGoods.Line::variantId).toList());
    var held =
        levels.held(tenant, List.of(from, to), products.keySet()).stream()
            .collect(Collectors.toMap(Place::of, Function.identity()));
    var spent = replays.of(tenant, input);
    if (spent.isPresent()) return new Outcome(true, lists.of(spent.get()));
    branches.checkOpen(tenant, from);
    branches.checkOpen(tenant, to);
    var going =
        lines.stream()
            .map(
                line ->
                    goods.going(
                        line,
                        products.get(line.variantId()),
                        held.get(new Place(line.variantId(), from))))
            .toList();
    Instant at = Times.now(clock);
    var transfer = transfer(caller, input, at);
    for (var each : going)
      move(each, held.get(new Place(each.from().variantId, to)), transfer, caller);
    return new Outcome(false, lists.of(transfer));
  }

  /**
   * What is on hand there is asked for each line: two can be of one level. Goods in a lot enter the
   * one of the same code and expiry, made when there is none.
   */
  private void move(
      TransferGoods.Going going, StockLevel to, StockTransfer transfer, Caller caller) {
    var sent = Change.sent(going.quantity(), transfer.id);
    var arrived = Change.arrived(going.quantity(), transfer.id);
    within(
        going.line().at() + ".quantity",
        () -> StockRules.adjusted(to.onHand, StockRules.Reason.TRANSFER_IN, going.quantity()));
    var lot = going.lot();
    if (lot == null) {
      levels.move(going.from(), sent, caller, transfer.at);
      levels.move(to, arrived, caller, transfer.at);
      return;
    }
    levels.moveLot(going.from(), lot, sent, caller, transfer.at);
    var same = lots.named(to, new LotRules.Identity(lot.code, lot.expiresOn), transfer.at);
    levels.moveLot(to, same, arrived, caller, transfer.at);
  }

  private static StockTransfer transfer(
      Caller caller, StockTransfers.Request input, Instant at) {
    var transfer = new StockTransfer();
    transfer.tenantId = caller.tenantId();
    transfer.fromBranchId = input.fromBranchId();
    transfer.toBranchId = input.toBranchId();
    transfer.note = input.keptNote();
    transfer.actorUserId = caller.userId();
    transfer.at = at;
    transfer.idempotencyKey = input.idempotencyKey();
    transfer.persist();
    return transfer;
  }
}
