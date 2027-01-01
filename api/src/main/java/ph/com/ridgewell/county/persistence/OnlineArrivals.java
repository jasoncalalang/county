package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.Optional;
import ph.com.ridgewell.county.domain.OnlineRecords.Arrival;
import ph.com.ridgewell.county.domain.OnlineRules.SessionState;

/**
 * Money that came into a session, whoever told of it (ADR 0027, 10). It takes the locks that
 * recording a payment takes: the reseller for writing, then the order, shared.
 */
@ApplicationScoped
public class OnlineArrivals {
  @Inject Clock clock;
  @Inject Orders orders;
  @Inject Payments payments;

  /**
   * Records it once. The reseller is the session's: their link may be blocked or expired by now.
   * What came in test mode is no money, so it pays the session and nothing else.
   */
  @Transactional
  void arrived(long sessionId, Arrival arrival) {
    var session = PaymentSession.held(sessionId);
    if (session.currentState() == SessionState.PAID) return;
    orders.order(session.tenantId, session.orderId, session.resellerId, PESSIMISTIC_READ);
    var at = Times.now(clock);
    PaymentConnection connection = PaymentConnection.findById(session.connectionId);
    if (connection.live)
      session.paymentId = payments.arrived(session, arrival, Optional.of(arrival.amount()), at);
    session.channel = arrival.channel();
    session.close(SessionState.PAID, at);
  }
}
