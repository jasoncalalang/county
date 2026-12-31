package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/**
 * Whether the goods of a product that come in must name a lot (ADR 0025), on top of its stock
 * being tracked. Lock order: the product, then the levels of its variants.
 */
@ApplicationScoped
public class LotTracking {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject StockLists lists;
  @Inject Tenants tenants;

  /** Turns lots on. Nothing moves: what is on hand is in no lot until it is sorted or counted. */
  @Transactional
  public Results.ProductStock start(String subject, long productId) {
    var caller = tenants.caller(subject);
    var product = held(caller, productId);
    if (!product.stockTracked) throw Refusal.conflict("Track stock first");
    if (product.lotsTracked) throw Refusal.conflict("Lots are already tracked");
    levels.heldEverywhere(product.tenantId, ProductVariant.idsOf(product));
    product.lotsTracked = true;
    return recorded(caller, product, Audit.Action.LOT_TRACKING_STARTED, Times.now(clock));
  }

  /**
   * Turns lots off: what is in the product's lots is then in none, and what of it is expired is
   * available again (plan PI12, decision 26). The lots themselves stay, with their codes and dates.
   */
  @Transactional
  public Results.ProductStock stop(String subject, long productId) {
    var caller = tenants.caller(subject);
    var product = held(caller, productId);
    Lots.checkLotsTracked(product);
    var held = levels.heldEverywhere(product.tenantId, ProductVariant.idsOf(product));
    Instant at = Times.now(clock);
    for (var level : held) levels.emptyLots(level, caller, at);
    product.lotsTracked = false;
    return recorded(caller, product, Audit.Action.LOT_TRACKING_STOPPED, at);
  }

  private static Product held(Caller caller, long productId) {
    return Product.inTenant(caller.tenantId(), productId, PESSIMISTIC_WRITE)
        .orElseThrow(Refusal::notFound);
  }

  private Results.ProductStock recorded(
      Caller caller, Product product, Audit.Action action, Instant at) {
    auditLog.record(caller, at, action, Audit.Target.product(product.id), List.of());
    return lists.of(product);
  }
}
