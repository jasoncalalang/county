package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.StockTransfers;
import ph.com.ridgewell.county.domain.TransferRules;
import ph.com.ridgewell.county.domain.TransferRules.Bucket;

/** What the lines of a transfer take: which goods, and whether they are there to go. */
@ApplicationScoped
class TransferGoods {
  @Inject StockLots lots;
  @Inject StockMoves moves;

  /** A line, of goods in no lot, null then, or of one: {@code at} is where the request has it. */
  record Line(String at, long variantId, Long lotId, BigDecimal quantity) {}

  /** So much of what a held level holds, in no lot, null then, or in one. */
  record Going(StockLevel from, StockLot lot, BigDecimal quantity) {}

  /**
   * The lines of a request in the order they were sent, those of lots last. Only ids are read: a
   * lot is loaded once its level is held.
   */
  List<Line> lines(long tenant, StockTransfers.Request input) {
    List<Line> lines = new ArrayList<>();
    for (int i = 0; i < input.lines().size(); i++) {
      var line = input.lines().get(i);
      lines.add(new Line("lines[" + i + "]", line.variantId(), null, line.quantity()));
    }
    for (int i = 0; i < input.lotLines().size(); i++) {
      var line = input.lotLines().get(i);
      var place = lots.placeOf(tenant, line.lotId()).orElseThrow(Refusal::notFound);
      lines.add(
          new Line("lotLines[" + i + "]", place.variantId(), line.lotId(), line.quantity()));
    }
    return lines;
  }

  /** What a line takes from its held level, of a product held for sharing. */
  Going going(Line line, Product product, StockLevel from) {
    StockMoves.checkTracked(product);
    StockLot lot = line.lotId() == null ? null : StockLot.findById(line.lotId());
    var quantity =
        within(
            line.at() + ".quantity",
            () ->
                TransferRules.taken(
                    line.quantity(),
                    moves.fractional(product),
                    lot == null ? Bucket.ON_HAND : Bucket.LOT,
                    lot == null ? from.onHand : lot.onHand));
    return new Going(from, lot, quantity);
  }
}
