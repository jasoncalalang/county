package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.OnlineRecords.Checkout;
import ph.com.ridgewell.county.domain.OnlineRecords.Reading;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.paymongo.PayMongoClient;
import ph.com.ridgewell.county.paymongo.ProviderFailure;
import ph.com.ridgewell.county.paymongo.ProviderFailure.Kind;
import ph.com.ridgewell.county.persistence.OnlineSessionStore.Next;

/**
 * Pay, for the reseller of an order's link (ADR 0027, 3). It calls PayMongo, so it has no
 * transaction of its own and holds no lock: {@link OnlineSessionStore} has each short one.
 */
@ApplicationScoped
public class OnlineCheckout {
  @Inject OnlineArrivals arrivals;
  @Inject OnlineLog log;
  @Inject PayMongoClient payMongo;
  @Inject PublicAddress address;
  @Inject OnlineSessionStore sessions;

  @ConfigProperty(name = "county.paymongo.checkout-origin")
  String checkoutOrigin;

  /** Where to pay what the order owes now: in the session it has, or in one made for it. */
  public Checkout start(String token, long orderId) {
    for (int pass = 1; pass <= OnlineRules.PASSES; pass++) {
      switch (sessions.next(token, orderId)) {
        case Next.HandOut session -> {
          return new Checkout(session.address());
        }
        case Next.Make session -> make(session);
        case Next.Expire session -> expire(session);
      }
    }
    throw OnlineSessionStore.inProgress();
  }

  /** The payer comes back to a page that has no link in its address (ADR 0027, 4). */
  private void make(Next.Make session) {
    try {
      var made =
          payMongo.createSession(
              session.key(),
              session.requestKey(),
              session.orderNumber(),
              OnlineRules.centavos(session.amount()),
              address.of("/order/payment-return"));
      if (!OnlineRules.checkout(made.address(), checkoutOrigin))
        throw new ProviderFailure(Kind.UNAVAILABLE);
      sessions.opened(session.id(), made);
    } catch (ProviderFailure e) {
      if (e.kind() == Kind.REFUSED) sessions.refused(session.id());
      if (e.kind() == Kind.REFUSED || e.kind() == Kind.KEY_REJECTED)
        log.session(e.kind(), session.id());
      throw notNow();
    }
  }

  private void expire(Next.Expire session) {
    try {
      payMongo.expireSession(session.key(), session.providerId());
    } catch (ProviderFailure e) {
      if (e.kind() != Kind.REFUSED) throw notNow();
      expiredBefore(session);
    }
    sessions.expired(session.id());
  }

  /**
   * PayMongo refused to expire the session. It does when one is paid, is being paid or is expired
   * already, and only the last lets another be made.
   */
  private void expiredBefore(Next.Expire session) {
    var reading = reading(session);
    switch (reading.kind()) {
      case EXPIRED -> {}
      case PAID -> {
        arrivals.arrived(session.id(), reading.arrival());
        throw Refusal.conflict("This order was just paid");
      }
      case ACTIVE -> throw OnlineSessionStore.inProgress();
      case NOT_UNDERSTOOD -> throw notNow();
    }
  }

  private Reading reading(Next.Expire session) {
    try {
      return payMongo.readSession(session.key(), session.providerId());
    } catch (ProviderFailure e) {
      throw notNow();
    }
  }

  private static Refusal notNow() {
    return Refusal.unavailable("Online payment is not available right now");
  }
}
