package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.OnlineRules.SessionState;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.persistence.OnlineConnectionStore.Current;

/**
 * Says what to ask PayMongo of an order, and keeps when it was asked: under its reseller, for
 * writing, and then the order, shared (ADR 0027, 12). Nothing here calls PayMongo.
 */
@ApplicationScoped
public class OnlineCheckStore {
  @Inject Clock clock;
  @Inject OnlineConnectionStore connections;
  @Inject OnlineOffers offers;
  @Inject Orders orders;
  @Inject ResellerLinks links;
  @Inject Tenants tenants;

  /** What a check does with an order. */
  sealed interface Due {
    /** Nothing: no payment is awaited. */
    record Nothing() implements Due {}

    /** Nothing, and why: PayMongo cannot be asked, or was called for it just now. */
    record Cannot(Refusal why) implements Due {}

    /**
     * Asks of this session with this key.
     *
     * @param ofAnother whether an earlier key made it
     * @param offered whether the order can still be paid online; if not, nobody is to pay in it
     */
    record Ask(long id, Secret key, String providerId, boolean ofAnother, boolean offered)
        implements Due {}
  }

  /** For an order of the link's reseller. */
  @Transactional
  Due ofLink(String token, long orderId) {
    var reseller = links.resolve(token, PESSIMISTIC_WRITE);
    return of(orders.order(reseller.tenantId, orderId, reseller.id, PESSIMISTIC_READ));
  }

  /** For an order of the caller's business. */
  @Transactional
  Due ofMember(String subject, long orderId) {
    long tenant = tenants.caller(subject).tenantId();
    long reseller = SalesOrder.resellerOf(tenant, orderId).orElseThrow(Refusal::notFound);
    Reseller.inTenant(tenant, reseller, PESSIMISTIC_WRITE).orElseThrow(Refusal::notFound);
    return of(orders.order(tenant, orderId, null, PESSIMISTIC_READ));
  }

  private Due of(SalesOrder order) {
    return PaymentSession.live(order)
        .filter(session -> session.currentState() == SessionState.OPEN)
        .map(
            session ->
                connections
                    .current(order.tenantId)
                    .filter(account -> account.mode() == connections.mode(session.connectionId))
                    .map(account -> of(session, order, account))
                    .orElseGet(OnlineCheckStore::notInThisMode))
        .orElseGet(Due.Nothing::new);
  }

  private Due of(PaymentSession session, SalesOrder order, Current account) {
    var now = Times.now(clock);
    if (session.calledAt.isAfter(now.minus(OnlineRules.READ_EVERY)))
      return new Due.Cannot(
          Refusal.conflict("PayMongo was asked less than a minute ago. Try again shortly."));
    session.calledAt = now;
    return new Due.Ask(
        session.id,
        account.key(),
        session.providerId,
        session.connectionId != account.id(),
        offers.due(order).isPresent());
  }

  private static Due notInThisMode() {
    return new Due.Cannot(
        Refusal.conflict(
            "Online payments are not connected in this payment's mode, so PayMongo cannot be"
                + " asked."));
  }
}
