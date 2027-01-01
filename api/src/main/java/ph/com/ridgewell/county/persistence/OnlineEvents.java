package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.paymongo.PayMongoJson;

/** What PayMongo tells county without being asked (ADR 0027, 7). */
@ApplicationScoped
public class OnlineEvents {
  @Inject OnlineArrivals arrivals;

  /** An event sent to the endpoint with this hook. */
  @Transactional
  public void received(String hook, byte[] body) {
    var connection = PaymentConnection.byHook(hook).orElseThrow(Refusal::notFound);
    var event = PayMongoJson.event(body);
    long session = PaymentSession.named(connection.id, event.sessionId()).orElseThrow();
    arrivals.arrived(session, event.reading().arrival());
  }
}
