package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import ph.com.ridgewell.county.domain.OnlineRecords.ConnectionState;
import ph.com.ridgewell.county.domain.OnlineRecords.Kind;
import ph.com.ridgewell.county.domain.OnlineRecords.Reading;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.paymongo.PayMongoJson;
import ph.com.ridgewell.county.paymongo.PayMongoSignature;

/**
 * What PayMongo tells county without being asked (ADR 0027, 7). Until the signature holds, one row
 * is read and nothing is locked, written or logged.
 */
@ApplicationScoped
public class OnlineEvents {
  @Inject OnlineArrivals arrivals;
  @Inject Clock clock;
  @Inject OnlineConnectionStore connections;
  @Inject OnlineLog log;
  @Inject OnlineSessionStore sessions;

  /**
   * An event sent to the endpoint with this hook. One that county has no use for is taken, or
   * PayMongo would switch the endpoint off.
   */
  public void received(String hook, String signature, byte[] body) {
    var endpoint = connections.endpoint(hook).orElseThrow(Refusal::notFound);
    if (endpoint.secret().isEmpty()) {
      log.connection(ConnectionState.UNREADABLE, endpoint.id());
      throw sendAgain();
    }
    if (!PayMongoSignature.holds(
        signature, body, endpoint.secret().get(), endpoint.mode(), Times.now(clock)))
      throw Refusal.notFound();
    var event = PayMongoJson.event(body);
    switch (event.topic()) {
      case ANOTHER -> {}
      case UNNAMED -> log.connection(event.topic(), endpoint.id());
      case PAID_SESSION ->
          sessions
              .named(endpoint.id(), event.sessionId())
              .ifPresent(session -> paid(session, event.reading()));
    }
  }

  private void paid(long session, Reading reading) {
    if (reading.kind() != Kind.PAID) {
      log.session(Kind.NOT_UNDERSTOOD, session);
      throw sendAgain();
    }
    arrivals.arrived(session, reading.arrival());
  }

  /** PayMongo sends an event again that was not taken. */
  private static Refusal sendAgain() {
    return Refusal.unavailable("The event was not taken. Send it again.");
  }
}
