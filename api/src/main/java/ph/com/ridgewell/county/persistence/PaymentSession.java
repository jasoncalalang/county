package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ph.com.ridgewell.county.domain.OnlineRecords.OrderSession;
import ph.com.ridgewell.county.domain.OnlineRecords.OrderSessionState;
import ph.com.ridgewell.county.domain.OnlineRules.SessionState;
import ph.com.ridgewell.county.domain.Wire;

/**
 * A PayMongo checkout session for what one order owed (ADR 0027), and the payment it brought. It is
 * written under its reseller, for writing, and an order has one that is being made or is open.
 */
@Entity
@Table(name = "payment_session")
public class PaymentSession extends PanacheEntityBase {
  private static final List<String> LIVE =
      List.of(SessionState.CREATING.wire(), SessionState.OPEN.wire());

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "reseller_id")
  public long resellerId;

  @Column(name = "order_id")
  public long orderId;

  /** The {@link PaymentConnection} whose key made it. */
  @Column(name = "connection_id")
  public long connectionId;

  /** What makes a request sent again the same one to PayMongo. */
  @Column(name = "request_key")
  public UUID requestKey;

  /** What the order owed when the session was made. */
  public BigDecimal amount;

  /** One of {@link SessionState}, as it is stored. */
  public String state;

  /** What PayMongo calls it; null until PayMongo answered. */
  @Column(name = "provider_id")
  public String providerId;

  /** Where a payer pays it: whoever has the address can, so it is never logged. */
  @Column(name = "checkout_url")
  public String checkoutUrl;

  /** The payment it brought; null for none, also once a test session is paid. */
  @Column(name = "payment_id")
  public Long paymentId;

  /** What PayMongo names as the way it was paid; null for none that county keeps. */
  public String channel;

  @Column(name = "created_at")
  public Instant createdAt;

  /** When county last called PayMongo for it. */
  @Column(name = "called_at")
  public Instant calledAt;

  /** When Pay last began an expiry of it. */
  @Column(name = "expiry_called_at")
  public Instant expiryCalledAt;

  @Column(name = "closed_at")
  public Instant closedAt;

  public SessionState currentState() {
    return Wire.parse(SessionState.class, state);
  }

  void moveTo(SessionState target) {
    state = target.wire();
  }

  /** Nothing more is paid into it: the order can have another at once. */
  void close(SessionState target, Instant at) {
    moveTo(target);
    closedAt = at;
    flush();
  }

  /** What the business is told of this order: its newest session, when open or paid in test mode. */
  static Optional<OrderSession> shown(SalesOrder order) {
    return PaymentSession.<PaymentSession>find(
            "tenantId = ?1 and orderId = ?2 order by id desc", order.tenantId, order.id)
        .firstResultOptional()
        .filter(
            session ->
                switch (session.currentState()) {
                  case OPEN -> true;
                  case PAID -> session.paymentId == null;
                  case CREATING, EXPIRED, ABANDONED -> false;
                })
        .map(
            session ->
                new OrderSession(
                    session.currentState() == SessionState.OPEN
                        ? OrderSessionState.OPEN
                        : OrderSessionState.TEST_PAID,
                    session.amount,
                    session.createdAt));
  }

  /** The session PayMongo calls this, made with the key of this connection; its id. */
  static Optional<Long> named(long connectionId, String providerId) {
    return PaymentSession.<PaymentSession>find(
            "connectionId = ?1 and providerId = ?2", connectionId, providerId)
        .singleResultOptional()
        .map(session -> session.id);
  }

  /** The session, read only once its reseller is held, for writing. */
  static PaymentSession held(long id) {
    Reseller.findById(resellerOf(id), LockModeType.PESSIMISTIC_WRITE);
    return findById(id);
  }

  /** Whose session it is: read before its reseller is held. */
  private static long resellerOf(long id) {
    return getEntityManager()
        .createQuery("select s.resellerId from PaymentSession s where s.id = :id", Long.class)
        .setParameter("id", id)
        .getSingleResult();
  }

  /** The session of this order that is being made or is open. */
  static Optional<PaymentSession> live(SalesOrder order) {
    return find(
            "tenantId = ?1 and orderId = ?2 and state in ?3",
            order.tenantId,
            order.id,
            LIVE)
        .firstResultOptional();
  }
}
