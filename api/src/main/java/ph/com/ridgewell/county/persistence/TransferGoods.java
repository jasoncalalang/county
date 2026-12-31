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
  @Inject StockLevels levels;
  @Inject StockLots lots;
  @Inject StockMoves moves;

  /** A line, of goods in no lot, null then, or of one: {@code at} is where the request has it. */
  record Line(String at, long variantId, Long lotId, BigDecimal quantity) {}

  /** So much of what a held level holds, in no lot, null then, or in one. */
  record Going(Line line, StockLevel from, StockLot lot, BigDecimal quantity) {}

  /**
   * The lines of a request in the order they were sent, those of lots last. Only ids are read: a
   * lot is loaded once its level is held.
   */
  List<Line> lines(long tenant, StockTransfers.Request input) {
    TransferRules.checkLines(
        input.lines().stream().map(StockTransfers.Line::variantId).toList(),
        input.lotLines().stream().map(StockTransfers.LotLine::lotId).toList());
    List<Line> lines = new ArrayList<>();
    for (int i = 0; i < input.lines().size(); i++) {
      var line = input.lines().get(i);
      lines.add(new Line("lines[" + i + "]", line.variantId(), null, line.quantity()));
    }
    for (int i = 0; i < input.lotLines().size(); i++) {
      var line = input.lotLines().get(i);
      var place = lots.placeOf(tenant, line.lotId()).orElseThrow(Refusal::notFound);
      String at = "lotLines[" + i + "]";
      if (place.branchId() != input.fromBranchId())
        throw Refusal.field(at + ".lotId", "This lot is at another branch");
      lines.add(new Line(at, place.variantId(), line.lotId(), line.quantity()));
    }
    return lines;
  }

  /** What a line takes from its held level, of a product held for sharing. */
  Going going(Line line, Product product, StockLevel from) {
    StockMoves.checkTracked(product);
    if (line.lotId() != null) {
      Lots.checkLotsTracked(product);
      StockLot lot = StockLot.findById(line.lotId());
      return going(line, product, from, lot, Bucket.LOT, lot.onHand);
    }
    if (product.lotsTracked)
      return going(line, product, from, null, Bucket.WITHOUT_LOT, levels.withoutLot(from));
    return going(line, product, from, null, Bucket.ON_HAND, from.onHand);
  }

  private Going going(
      Line line, Product product, StockLevel from, StockLot lot, Bucket bucket, BigDecimal there) {
    var quantity =
        within(
            line.at() + ".quantity",
            () ->
                TransferRules.taken(
                    line.quantity(),
                    moves.fractional(product),
                    bucket,
                    there));
    return new Going(line, from, lot, quantity);
  }
}
