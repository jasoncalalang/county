package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.util.Optional;
import ph.com.ridgewell.county.domain.OnlineRecords.Offer;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;
import ph.com.ridgewell.county.domain.OnlineRules.SessionState;

/** What can be paid online of an order, as its reseller's link is told (ADR 0027, 4). */
@ApplicationScoped
public class OnlineOffers {
  @Inject OnlineConnectionStore connections;
  @Inject Orders orders;
  @Inject Receivables receivables;
  @Inject ResellerLinks links;

  @Transactional
  public Offer of(String token, long orderId) {
    var reseller = links.resolve(token, NONE);
    return of(orders.order(reseller.tenantId, orderId, reseller.id, NONE));
  }

  private Offer of(SalesOrder order) {
    boolean waiting =
        PaymentSession.live(order)
            .filter(session -> session.currentState() == SessionState.OPEN)
            .isPresent();
    return due(order)
        .flatMap(
            due ->
                connections
                    .current(order.tenantId)
                    .map(account -> new Offer(true, due, account.mode() == Mode.TEST, waiting)))
        .orElseGet(() -> new Offer(false, null, false, waiting));
  }

  /** What is to be paid of an order that can be paid online; nothing of one that cannot. */
  Optional<BigDecimal> due(SalesOrder order) {
    var money = receivables.of(order);
    return OnlineRules.offered(money, order.currentStatus(), order.paid)
        ? Optional.of(money.due())
        : Optional.empty();
  }
}
