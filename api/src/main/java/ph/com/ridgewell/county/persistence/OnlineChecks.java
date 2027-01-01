package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;
import ph.com.ridgewell.county.domain.OnlineRecords;
import ph.com.ridgewell.county.domain.OnlineRecords.Offer;
import ph.com.ridgewell.county.domain.OnlineRecords.Reading;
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
  @Inject OnlineLog log;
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

  /** What is not understood changes nothing, and is told to who runs county as well. */
  private Optional<Refusal> unanswered(Due.Ask session) {
    try {
      var reading = reading(session);
      switch (reading.kind()) {
        case PAID -> arrivals.arrived(session.id(), reading.arrival());
        case EXPIRED -> sessions.expired(session.id());
        case ACTIVE -> {}
        case NOT_UNDERSTOOD -> {
          log.session(reading.kind(), session.id());
          return Optional.of(notUnderstood());
        }
      }
      return Optional.empty();
    } catch (ProviderFailure e) {
      return Optional.of(why(e.kind(), session));
    }
  }

  /**
   * What PayMongo says of the session. One that nobody is to pay any more it is asked to close, and
   * when it refuses, because somebody is paying, the session is as it was read.
   */
  private Reading reading(Due.Ask session) {
    var reading = payMongo.readSession(session.key(), session.providerId());
    if (reading.kind() != OnlineRecords.Kind.ACTIVE || session.offered()) return reading;
    try {
      return payMongo.expireSession(session.key(), session.providerId());
    } catch (ProviderFailure e) {
      if (e.kind() != ProviderFailure.Kind.REFUSED) throw e;
      return reading;
    }
  }

  private Refusal why(ProviderFailure.Kind kind, Due.Ask session) {
    return switch (kind) {
      case UNAVAILABLE -> Refusal.unavailable("PayMongo did not answer. Try again.");
      case KEY_REJECTED ->
          Refusal.unavailable(
              "PayMongo no longer accepts the stored key. The owner replaces it in Settings.");
      case UNKNOWN ->
          session.ofAnother()
              ? Refusal.conflict("PayMongo does not know this payment under the key now stored.")
              : notUnderstood(kind, session);
      case REFUSED -> notUnderstood(kind, session);
    };
  }

  private Refusal notUnderstood(ProviderFailure.Kind kind, Due.Ask session) {
    log.session(kind, session.id());
    return notUnderstood();
  }

  private static Refusal notUnderstood() {
    return Refusal.unavailable("PayMongo's answer was not understood. Nothing was changed.");
  }
}
