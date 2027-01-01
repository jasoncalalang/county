package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.Optional;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.OnlineRules.SessionState;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Secret;

/**
 * Says what to ask PayMongo of an order, and keeps when it was asked: under its reseller, for
 * writing, and then the order, shared (ADR 0027, 12). Nothing here calls PayMongo.
 */
@ApplicationScoped
public class OnlineCheckStore {
  @Inject Clock clock;
  @Inject OnlineConnectionStore connections;
  @Inject Orders orders;
  @Inject ResellerLinks links;
  @Inject Tenants tenants;

  /** The session to ask of, and the key to ask with. */
  record Ask(long id, Secret key, String providerId) {}

  /** For an order of the link's reseller. */
  @Transactional
  Optional<Ask> ofLink(String token, long orderId) {
    var reseller = links.resolve(token, PESSIMISTIC_WRITE);
    return of(orders.order(reseller.tenantId, orderId, reseller.id, PESSIMISTIC_READ));
  }

  /** For an order of the caller's business. */
  @Transactional
  Optional<Ask> ofMember(String subject, long orderId) {
    long tenant = tenants.caller(subject).tenantId();
    long reseller = SalesOrder.resellerOf(tenant, orderId).orElseThrow(Refusal::notFound);
    Reseller.inTenant(tenant, reseller, PESSIMISTIC_WRITE).orElseThrow(Refusal::notFound);
    return of(orders.order(tenant, orderId, null, PESSIMISTIC_READ));
  }

  /** Nothing to ask when the order has no open session, or PayMongo was called for it just now. */
  private Optional<Ask> of(SalesOrder order) {
    var open =
        PaymentSession.live(order)
            .filter(session -> session.currentState() == SessionState.OPEN);
    var account = connections.current(order.tenantId);
    if (open.isEmpty() || account.isEmpty()) return Optional.empty();
    var session = open.get();
    var now = Times.now(clock);
    if (session.connectionId != account.get().id()
        || session.calledAt.isAfter(now.minus(OnlineRules.READ_EVERY))) return Optional.empty();
    session.calledAt = now;
    return Optional.of(new Ask(session.id, account.get().key(), session.providerId));
  }
}
