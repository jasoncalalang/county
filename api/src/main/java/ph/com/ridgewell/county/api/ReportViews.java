package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Results;

/** The wire form of a reseller's statement of account. */
final class ReportViews {
  private ReportViews() {}

  static Views.Statement statement(Results.Statement s) {
    return new Views.Statement(
        s.resellerId(),
        s.resellerName(),
        s.resellerMobile(),
        s.from().toString(),
        s.to().toString(),
        WireTimes.instant(s.generatedAt()),
        s.orders().stream()
            .map(
                o ->
                    new Views.StatementOrder(
                        o.id(), o.number(), o.deliveryDate().toString(), o.total(), o.paid()))
            .toList(),
        s.delivered(),
        s.paid(),
        s.unpaid());
  }
}
