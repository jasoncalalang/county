package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.PaymentRules;
import ph.com.ridgewell.county.domain.Refusal;

/** Writes the ledger of what resellers paid (ADR 0026), and nothing else does. */
@ApplicationScoped
public class Payments {
  @Inject Clock clock;
  @Inject PaymentLists lists;
  @Inject PaymentSplits splits;
  @Inject Tenants tenants;

  /** Records what a reseller paid and what of it is for which order: all of it or nothing. */
  @Transactional
  public PaymentRecords.Payment record(
      String subject, long resellerId, PaymentRecords.Draft draft) {
    var caller = tenants.caller(subject);
    var reseller =
        Reseller.inTenant(caller.tenantId(), resellerId, NONE).orElseThrow(Refusal::notFound);
    var orders = splits.orders(reseller, draft.split());
    Instant at = Times.now(clock);
    Refusal.within("paidOn", () -> PaymentRules.paidOn(draft.paidOn(), Quotes.today(at)));
    splits.check(reseller, orders, draft.split());
    var payment = payment(caller, reseller, draft, at);
    for (var line : draft.split()) allocate(payment, line);
    return lists.of(payment);
  }

  private static Payment payment(
      Caller caller, Reseller reseller, PaymentRecords.Draft draft, Instant at) {
    var payment = new Payment();
    payment.tenantId = caller.tenantId();
    payment.resellerId = reseller.id;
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
