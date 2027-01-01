package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import ph.com.ridgewell.county.domain.OnlineRecords.Offer;
import ph.com.ridgewell.county.domain.OwnerOrder;
import ph.com.ridgewell.county.paymongo.PayMongoClient;
import ph.com.ridgewell.county.persistence.OnlineCheckStore.Ask;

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
    asks.ofLink(token, orderId).ifPresent(this::ask);
    return offers.of(token, orderId);
  }

  /** The order as it then is, for a member of its business. */
  public OwnerOrder byMember(String subject, long orderId) {
    asks.ofMember(subject, orderId).ifPresent(this::ask);
    return orders.get(subject, orderId);
  }

  private void ask(Ask session) {
    var reading = payMongo.readSession(session.key(), session.providerId());
    switch (reading.kind()) {
      case PAID -> arrivals.arrived(session.id(), reading.arrival());
      case EXPIRED -> sessions.expired(session.id());
      case ACTIVE, NOT_UNDERSTOOD -> {}
    }
  }
}
