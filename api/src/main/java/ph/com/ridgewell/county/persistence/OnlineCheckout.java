package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.OnlineRecords.Checkout;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.paymongo.PayMongoClient;
import ph.com.ridgewell.county.persistence.OnlineSessionStore.Next;

/**
 * Pay, for the reseller of an order's link (ADR 0027, 3). It calls PayMongo, so it has no
 * transaction of its own and holds no lock: {@link OnlineSessionStore} has each short one.
 */
@ApplicationScoped
public class OnlineCheckout {
  @Inject PayMongoClient payMongo;
  @Inject OnlineSessionStore sessions;

  @ConfigProperty(name = "county.public-url")
  String publicUrl;

  /** Where to pay what the order owes now: in the session it has, or in one made for it. */
  public Checkout start(String token, long orderId) {
    while (true) {
      switch (sessions.next(token, orderId)) {
        case Next.HandOut session -> {
          return new Checkout(session.address());
        }
        case Next.Make session -> make(session);
      }
    }
  }

  /** The payer comes back to a page that has no link in its address (ADR 0027, 4). */
  private void make(Next.Make session) {
    var made =
        payMongo.createSession(
            session.key(),
            session.requestKey(),
            session.orderNumber(),
            OnlineRules.centavos(session.amount()),
            publicUrl.replaceAll("/$", "") + "/order/payment-return");
    sessions.opened(session.id(), made);
  }
}
