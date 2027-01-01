package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.OnlineRecords.Arrival;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.PaymentRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Role;

/**
 * Writes the ledger of what resellers paid (ADR 0026), and nothing else does. Lock order: the
 * reseller for writing, then the orders of the split, shared, by ascending id. A void holds no
 * order.
 */
@ApplicationScoped
public class Payments {
  @Inject Clock clock;
  @Inject PaymentLists lists;
  @Inject PaymentReplays replays;
  @Inject PaymentSplits splits;
  @Inject Tenants tenants;

  /** The payment of a request, recorded now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, PaymentRecords.Payment payment) {}

  /**
   * Records what a reseller paid and what of it is for which order: all of it or nothing. The key
   * is read under the reseller and before every refusal that what is stored now can bring, so a
   * replay is answered with its payment whatever became of the orders since.
   */
  @Transactional
  public Outcome record(
      String subject, long resellerId, PaymentRecords.Draft draft) {
    var caller = tenants.caller(subject);
    var reseller =
        Reseller.inTenant(caller.tenantId(), resellerId, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    var spent = replays.of(reseller, draft);
    if (spent.isPresent()) return new Outcome(true, lists.of(caller.tenantId(), spent.get().id));
    var orders = splits.held(reseller, draft.split());
    Instant at = Times.now(clock);
    Refusal.within("paidOn", () -> PaymentRules.paidOn(draft.paidOn(), Quotes.today(at)));
    splits.check(reseller, orders, draft.split());
    long payment = written(caller, resellerId, draft, at);
    return new Outcome(false, lists.of(caller.tenantId(), payment));
  }

  /**
   * Records what PayMongo says came into a session, whose reseller and order the caller holds: as
   * the owner's, on whose account it came. So much of it as the line says is for the order. The key
   * is the session's, which brings one payment.
   */
  long arrived(
      PaymentSession session, Arrival arrival, Optional<BigDecimal> line, Instant at) {
    Business business = Business.findById(session.tenantId);
    return written(
        new Caller(business.ownerUserId, session.tenantId, Role.OWNER),
        session.resellerId,
        new PaymentRecords.Draft(
            arrival.amount(),
            PaymentRules.Method.OTHER,
            arrival.paymentRef(),
            "",
            Quotes.today(at),
            session.requestKey,
            line.map(amount -> new PaymentRecords.Line(session.orderId, amount)).stream().toList()),
        at);
  }

  /**
   * Voids a payment recorded by mistake, for a reason. One that is voided already is answered as it
   * is: with its first reason, and nothing written.
   */
  @Transactional
  public PaymentRecords.Payment voided(String subject, long paymentId, String reason) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    long reseller = Payment.resellerOf(tenant, paymentId).orElseThrow(Refusal::notFound);
    Reseller.inTenant(tenant, reseller, PESSIMISTIC_WRITE).orElseThrow(Refusal::notFound);
    if (!PaymentVoid.isOf(tenant, paymentId))
      voided(caller, reseller, paymentId, reason, Times.now(clock));
    return lists.of(tenant, paymentId);
  }

  private static void voided(
      Caller caller, long resellerId, long paymentId, String reason, Instant at) {
    var voided = new PaymentVoid();
    voided.paymentId = paymentId;
    voided.tenantId = caller.tenantId();
    voided.resellerId = resellerId;
    voided.reason = reason;
    voided.actorUserId = caller.userId();
    voided.at = at;
    voided.persist();
  }

  /** A payment and its lines, as they were checked; its id. */
  private static long written(
      Caller caller, long resellerId, PaymentRecords.Draft draft, Instant at) {
    var payment = payment(caller, resellerId, draft, at);
    for (var line : draft.split()) allocate(payment, line);
    return payment.id;
  }

  private static Payment payment(
      Caller caller, long resellerId, PaymentRecords.Draft draft, Instant at) {
    var payment = new Payment();
    payment.tenantId = caller.tenantId();
    payment.resellerId = resellerId;
    payment.amount = draft.amount();
    payment.method = draft.method().wire();
    payment.reference = draft.reference();
    payment.note = draft.note();
    payment.paidOn = draft.paidOn();
    payment.actorUserId = caller.userId();
    payment.at = at;
    payment.idempotencyKey = draft.idempotencyKey();
    payment.persist();
    return payment;
  }

  /** So much of a payment for an order, by who recorded the payment and at its time. */
  private static void allocate(Payment payment, PaymentRecords.Line line) {
    var allocation = new PaymentAllocation();
    allocation.tenantId = payment.tenantId;
    allocation.resellerId = payment.resellerId;
    allocation.paymentId = payment.id;
    allocation.orderId = line.orderId();
    allocation.amount = line.amount();
    allocation.actorUserId = payment.actorUserId;
    allocation.at = payment.at;
    allocation.persist();
  }
}
