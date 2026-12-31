package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.PaymentRecords;

/** The wire form of a reseller's statement of account. */
final class ReportViews {
  private ReportViews() {}

  static PaymentViews.Statement statement(PaymentRecords.Statement s) {
    return new PaymentViews.Statement(
        s.resellerId(),
        s.resellerName(),
        s.resellerMobile(),
        s.from().toString(),
        s.to().toString(),
        WireTimes.instant(s.generatedAt()),
        s.orders().stream()
            .map(
                o ->
                    new PaymentViews.StatementOrder(
                        o.id(),
                        o.number(),
                        o.deliveryDate().toString(),
                        o.total(),
                        o.paid(),
                        o.amountPaid(),
                        o.amountDue()))
            .toList(),
        s.delivered(),
        s.paid(),
        s.unpaid(),
        s.payments().stream()
            .map(
                p ->
                    new PaymentViews.StatementPayment(
                        p.paidOn().toString(), p.method().wire(), p.reference(), p.amount()))
            .toList(),
        s.owed(),
        s.credit());
  }
}
