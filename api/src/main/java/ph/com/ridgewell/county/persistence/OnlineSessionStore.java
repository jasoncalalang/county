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
 * Writes the sessions of orders, each under its reseller, for writing (ADR 0027, 10). Only what
 * reads what the order owes holds the order as well, shared. Nothing here calls PayMongo: it says
 * what to call it for, and keeps the answer.
 */
@ApplicationScoped
public class OnlineSessionStore {
  @Inject Clock clock;
  @Inject OnlineConnectionStore connections;
  @Inject OnlineOffers offers;
  @Inject Orders orders;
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

  /** Pay, pressed now on an order that can be paid: what it owes, and the account to pay into. */
  private record Press(SalesOrder order, BigDecimal due, Current account, Instant now) {}

  /** What is to be done for the order of a link, with a session stored when it has none. */
  @Transactional
  Next next(String token, long orderId) {
    var reseller = links.resolve(token, PESSIMISTIC_WRITE);
    var order = orders.order(reseller.tenantId, orderId, reseller.id, PESSIMISTIC_READ);
    var due =
        offers
            .due(order)
            .orElseThrow(() -> Refusal.conflict("This order cannot be paid online"));
    var account =
        connections
            .current(order.tenantId)
            .orElseThrow(OnlineSessionStore::noAccount);
    var press = new Press(order, due, account, Times.now(clock));
    var live = PaymentSession.live(order);
    if (live.isEmpty()) return begun(press);
    var session = live.get();
    return session.currentState() == SessionState.OPEN
        ? ofOpen(session, press)
        : ofBeingMade(session, press);
  }

  /**
   * Its address, when it is of the account in use and for what the order owes now. Any other is
   * expired first, with the key in use: a key made again is of the same account. A key of the other
   * mode cannot ask for it, and it is given up only when no money can come of it.
   */
  private Next ofOpen(PaymentSession session, Press press) {
    boolean ofAnother = session.connectionId != press.account().id();
    if (!ofAnother && session.amount.compareTo(press.due()) == 0)
      return new Next.HandOut(session.checkoutUrl);
    var mode = connections.mode(session.connectionId);
    if (mode != press.account().mode()) {
      if (mode == Mode.LIVE) throw noAccount();
      return insteadOf(session, press);
    }
    if (session.expiryCalledAt != null
        && session.expiryCalledAt.isAfter(press.now().minus(OnlineRules.EXPIRY_WAIT)))
      throw notNow();
    session.expiryCalledAt = press.now();
    return new Next.Expire(
        session.id, press.account().key(), session.providerId, ofAnother && mode == Mode.TEST);
  }

  /** The request again, unless PayMongo was just asked or nobody would know the answer. */
  private Next ofBeingMade(PaymentSession session, Press press) {
    if (session.calledAt.isAfter(press.now().minus(OnlineRules.CREATING_WAIT))) throw inProgress();
    if (session.connectionId != press.account().id()
        || session.createdAt.isBefore(press.now().minus(OnlineRules.CREATING_LOST)))
      return insteadOf(session, press);
    session.calledAt = press.now();
    return make(session, press);
  }

  /** Another, for one that is given up: no money can come of that. */
  private static Next insteadOf(PaymentSession session, Press press) {
    session.close(SessionState.ABANDONED, press.now());
    return begun(press);
  }

  private static Next make(PaymentSession session, Press press) {
    return new Next.Make(
        session.id,
        press.account().key(),
        session.requestKey,
        press.order().number,
        session.amount);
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

  private static Next begun(Press press) {
    var order = press.order();
    var session = new PaymentSession();
    session.tenantId = order.tenantId;
    session.resellerId = order.resellerId;
    session.orderId = order.id;
    session.connectionId = press.account().id();
    session.requestKey = UUID.randomUUID();
    session.amount = press.due();
    session.moveTo(SessionState.CREATING);
    session.createdAt = press.now();
    session.calledAt = press.now();
    session.persist();
    return make(session, press);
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
