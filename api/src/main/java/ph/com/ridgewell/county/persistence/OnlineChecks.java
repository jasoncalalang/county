package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;
import ph.com.ridgewell.county.domain.OnlineRecords.Kind;
import ph.com.ridgewell.county.domain.OnlineRecords.Offer;
import ph.com.ridgewell.county.domain.OwnerOrder;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.paymongo.PayMongoClient;
import ph.com.ridgewell.county.paymongo.ProviderFailure;
import ph.com.ridgewell.county.persistence.OnlineCheckStore.Due;

/**
 * Asks PayMongo for a payment that it did not tell of (ADR 0027, 10). It calls PayMongo, so it has
 * no transaction of its own and holds no lock: {@link OnlineCheckStore} has each short one.
 */
@ApplicationScoped
public class OnlineChecks {
  @Inject OnlineArrivals arrivals;
  @Inject OnlineCheckStore asks;
  @Inject OnlineOffers offers;
  @Inject Orders orders;
  @Inject PayMongoClient payMongo;
  @Inject OnlineSessionStore sessions;

  /** What the order's link then says of it: that PayMongo was asked is no matter to a reseller. */
  public Offer byLink(String token, long orderId) {
    unanswered(asks.ofLink(token, orderId));
    return offers.of(token, orderId);
  }

  /** The order as it then is, for a member of its business, or why PayMongo did not say. */
  public OwnerOrder byMember(String subject, long orderId) {
    var why = unanswered(asks.ofMember(subject, orderId));
    if (why.isPresent()) throw why.get();
    return orders.get(subject, orderId);
  }

  /** Asks what is to be asked; why there is no answer, if there is none. */
  private Optional<Refusal> unanswered(Due due) {
    return switch (due) {
      case Due.Nothing nothing -> Optional.empty();
      case Due.Cannot cannot -> Optional.of(cannot.why());
      case Due.Ask session -> unanswered(session);
    };
  }

  private Optional<Refusal> unanswered(Due.Ask session) {
    try {
      var reading = payMongo.readSession(session.key(), session.providerId());
      if (reading.kind() == Kind.ACTIVE && !session.offered())
        reading = payMongo.expireSession(session.key(), session.providerId());
      switch (reading.kind()) {
        case PAID -> arrivals.arrived(session.id(), reading.arrival());
        case EXPIRED -> sessions.expired(session.id());
        case ACTIVE, NOT_UNDERSTOOD -> {}
      }
      return Optional.empty();
    } catch (ProviderFailure e) {
      return e.kind() == ProviderFailure.Kind.UNKNOWN && session.ofAnother()
          ? Optional.of(
              Refusal.conflict("PayMongo does not know this payment under the key now stored."))
          : Optional.empty();
    }
  }
}
