package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.OnlineRecords.Checkout;
import ph.com.ridgewell.county.domain.OnlineRecords.Reading;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Secret;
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

  /**
   * Only PayMongo's own word that the session is expired lets another be made for the order: whoever
   * pays in two of them has paid twice. An answer that county does not understand is one for a
   * person, and the session stays as it is.
   */
  private void expire(Next.Expire session) {
    var reading = expiredOrRead(session);
    switch (reading.kind()) {
      case EXPIRED -> sessions.expired(session.id());
      case PAID -> {
        arrivals.arrived(session.id(), reading.arrival());
        throw Refusal.conflict("This order was just paid");
      }
      case ACTIVE -> throw OnlineSessionStore.inProgress();
      case NOT_UNDERSTOOD -> {
        log.session(reading.kind(), session.id());
        throw notNow();
      }
    }
  }

  /** What PayMongo says of the session once it was asked to expire it. */
  private Reading expiredOrRead(Next.Expire session) {
    try {
      return expiredOrRead(session.key(), session.providerId());
    } catch (ProviderFailure e) {
      if (e.kind() == Kind.REFUSED || e.kind() == Kind.UNKNOWN) log.session(e.kind(), session.id());
      throw notNow();
    }
  }

  /** PayMongo refuses to expire one that is paid, is being paid or is expired already. */
  private Reading expiredOrRead(Secret key, String providerId) {
    try {
      return payMongo.expireSession(key, providerId);
    } catch (ProviderFailure e) {
      if (e.kind() != Kind.REFUSED) throw e;
      return payMongo.readSession(key, providerId);
    }
  }

  private static Refusal notNow() {
    return Refusal.unavailable("Online payment is not available right now");
  }
}
