package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;
import ph.com.ridgewell.county.domain.OnlineRules.SessionState;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.PayMongoClient;
import ph.com.ridgewell.county.persistence.OnlineConnectionStore.Current;

/**
 * Writes the sessions of orders, each under its reseller, for writing, and then the order, shared
 * (ADR 0027, 12). Nothing here calls PayMongo: it says what to call it for, and keeps the answer.
 */
@ApplicationScoped
public class OnlineSessionStore {
  @Inject Clock clock;
  @Inject OnlineConnectionStore connections;
  @Inject Orders orders;
  @Inject Receivables receivables;
  @Inject ResellerLinks links;

  /** What Pay does with the session of an order. */
  sealed interface Next {
    /** Hands out the address of the open one. */
    record HandOut(String address) implements Next {}

    /** Has PayMongo make it, by a request that is the same one each time. */
    record Make(long id, Secret key, UUID requestKey, long orderNumber, BigDecimal amount)
        implements Next {}

    /**
     * Has PayMongo close it, because it is not for what the order owes now, or not of the key in use.
     * One without money, and of another key, is given up when PayMongo does not know it.
     */
    record Expire(long id, Secret key, String providerId, boolean mayBeUnknown) implements Next {}
  }

  /** What is to be done for the order of a link, with a session stored when it has none. */
  @Transactional
  Next next(String token, long orderId) {
    var reseller = links.resolve(token, PESSIMISTIC_WRITE);
    var order = orders.order(reseller.tenantId, orderId, reseller.id, PESSIMISTIC_READ);
    if (!OnlineRules.offered(receivables.of(order), order.currentStatus(), order.paid))
      throw Refusal.conflict("This order cannot be paid online");
    var account =
        connections
            .current(order.tenantId)
            .orElseThrow(OnlineSessionStore::noAccount);
    var now = Times.now(clock);
    var live = PaymentSession.live(order);
    if (live.isEmpty()) return begun(order, account, now);
    var session = live.get();
    return session.currentState() == SessionState.OPEN
        ? ofOpen(session, order, account, now)
        : ofBeingMade(session, order, account, now);
  }

  /**
   * Its address, when it is of the account in use and for what the order owes now. Any other is
   * expired first, with the key in use: a key made again is of the same account. A key of the other
   * mode cannot ask for it, and it is given up only when no money can come of it.
   */
  private Next ofOpen(PaymentSession session, SalesOrder order, Current account, Instant now) {
    boolean ofAnother = session.connectionId != account.id();
    if (!ofAnother && session.amount.compareTo(receivables.of(order).due()) == 0)
      return new Next.HandOut(session.checkoutUrl);
    var mode = connections.mode(session.connectionId);
    if (mode != account.mode()) {
      if (mode == Mode.LIVE) throw noAccount();
      session.close(SessionState.ABANDONED, now);
      return begun(order, account, now);
    }
    if (session.expiryCalledAt != null
        && session.expiryCalledAt.isAfter(now.minus(OnlineRules.EXPIRY_WAIT))) throw notNow();
    session.expiryCalledAt = now;
    return new Next.Expire(
        session.id, account.key(), session.providerId, ofAnother && mode == Mode.TEST);
  }

  /** The request again, unless PayMongo was just asked or nobody would know the answer. */
  private Next ofBeingMade(PaymentSession session, SalesOrder order, Current account, Instant now) {
    if (session.calledAt.isAfter(now.minus(OnlineRules.CREATING_WAIT))) throw inProgress();
    if (session.connectionId != account.id()
        || session.createdAt.isBefore(now.minus(OnlineRules.CREATING_LOST))) {
      session.close(SessionState.ABANDONED, now);
      return begun(order, account, now);
    }
    session.calledAt = now;
    return make(session, order, account);
  }

  private static Next make(PaymentSession session, SalesOrder order, Current account) {
    return new Next.Make(
        session.id, account.key(), session.requestKey, order.number, session.amount);
  }

  /**
   * Keeps what PayMongo answered: the session can now be paid. One that is no longer being made was
   * given up or paid meanwhile, and its address is handed to nobody.
   */
  @Transactional
  void opened(long id, PayMongoClient.Session made) {
    var session = beingMade(id).orElseThrow(OnlineSessionStore::inProgress);
    session.providerId = made.id();
    session.checkoutUrl = made.address();
    session.moveTo(SessionState.OPEN);
  }

  /** PayMongo closed it, so that nobody can pay it any more. */
  @Transactional
  void expired(long id) {
    closed(id, SessionState.EXPIRED);
  }

  /** PayMongo does not know it, and no money can come of it. */
  @Transactional
  void abandoned(long id) {
    closed(id, SessionState.ABANDONED);
  }

  private void closed(long id, SessionState state) {
    var session = PaymentSession.held(id);
    if (session.currentState() == SessionState.OPEN) session.close(state, Times.now(clock));
  }

  /**
   * PayMongo refused to make it, so it made none, and may have kept the refusal under the key of
   * the request: the next one is another request.
   */
  @Transactional
  void refused(long id) {
    beingMade(id).ifPresent(session -> session.requestKey = UUID.randomUUID());
  }

  /** The session PayMongo calls this, made with the key of this connection; its id. */
  @Transactional
  Optional<Long> named(long connectionId, String providerId) {
    return PaymentSession.named(connectionId, providerId);
  }

  private Next begun(SalesOrder order, Current account, Instant now) {
    var session = new PaymentSession();
    session.tenantId = order.tenantId;
    session.resellerId = order.resellerId;
    session.orderId = order.id;
    session.connectionId = account.id();
    session.requestKey = UUID.randomUUID();
    session.amount = receivables.of(order).due();
    session.moveTo(SessionState.CREATING);
    session.createdAt = now;
    session.calledAt = now;
    session.persist();
    return make(session, order, account);
  }

  /** The session if it is still being made. */
  private static Optional<PaymentSession> beingMade(long id) {
    return Optional.of(PaymentSession.held(id))
        .filter(session -> session.currentState() == SessionState.CREATING);
  }

  private static Refusal noAccount() {
    return Refusal.conflict("Online payment is not available");
  }

  static Refusal notNow() {
    return Refusal.unavailable("Online payment is not available right now");
  }

  static Refusal inProgress() {
    return Refusal.conflict("A payment for this order is in progress. Try again in a few minutes.");
  }
}
