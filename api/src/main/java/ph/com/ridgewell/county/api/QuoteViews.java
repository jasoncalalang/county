package ph.com.ridgewell.county.api;

import java.util.List;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of a quote and the quote lists. */
final class QuoteViews {
  private QuoteViews() {}

  static Views.Quote quote(Results.Quote q) {
    return new Views.Quote(
        q.id(),
        q.resellerId(),
        q.resellerName(),
        q.number(),
        WireTimes.instant(q.createdAt()),
        q.deliveryDate().toString(),
        q.expiresOn().toString(),
        q.status().wire(),
        q.total(),
        q.note(),
        q.acceptedOrderId(),
        WireTimes.instant(q.sentAt()),
        WireTimes.instant(q.acceptedAt()),
        WireTimes.instant(q.declinedAt()),
        WireTimes.instant(q.cancelledAt()),
        q.lines().stream()
            .map(
                l ->
                    new Views.QuoteLine(
                        l.sellingUnitId(),
                        l.productId(),
                        l.productName(),
                        l.variantLabel(),
                        l.unit(),
                        l.fractional(),
                        Quantity.wire(l.quantity()),
                        l.price(),
                        l.total()))
            .toList());
  }

  static Views.QuoteSummary summary(Results.QuoteSummary q) {
    return new Views.QuoteSummary(
        q.id(),
        q.number(),
        q.resellerId(),
        q.resellerName(),
        WireTimes.instant(q.createdAt()),
        q.deliveryDate().toString(),
        q.expiresOn().toString(),
        q.status().wire(),
        q.total());
  }

  static List<Views.QuoteSummary> summaries(List<Results.QuoteSummary> quotes) {
    return quotes.stream().map(QuoteViews::summary).toList();
  }

  static Views.QuoteCounts counts(Results.QuoteCounts c) {
    return new Views.QuoteCounts(
        c.draft(), c.sent(), c.accepted(), c.declined(), c.expired(), c.cancelled());
  }
}
