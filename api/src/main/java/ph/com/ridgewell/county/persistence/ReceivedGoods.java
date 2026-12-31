package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * What came of a line of a purchase order this transaction holds, checked but for its lot, which
 * takes the day; {@code at} is where the request says so.
 */
record ReceivedGoods(
    String at, OrderedGoods goods, BigDecimal quantity, LotRules.Identity typed) {

  /**
   * What a request says came, in the order sent, or the first of it that is refused; {@code goods}
   * are the lines of the purchase order and {@code received} is what came of each before.
   */
  static List<ReceivedGoods> of(
      List<OrderedGoods> goods,
      Map<Long, BigDecimal> received,
      List<Purchases.ArrivedLine> lines) {
    var ordered = ordered(goods, lines);
    checkShown(received, lines);
    return came(ordered, lines);
  }

  /** The lines of a purchase order by id; one of these that is not of it is not found. */
  private static Map<Long, OrderedGoods> ordered(
      List<OrderedGoods> goods, List<Purchases.ArrivedLine> lines) {
    Map<Long, OrderedGoods> ordered =
        goods.stream().collect(Collectors.toMap(each -> each.line().id, Function.identity()));
    if (!lines.stream().allMatch(line -> ordered.containsKey(line.lineId())))
      throw Refusal.notFound();
    return ordered;
  }

  /**
   * Refuses a receipt made on figures that moved: goods that two people received at once would be
   * counted twice.
   */
  private static void checkShown(
      Map<Long, BigDecimal> received, List<Purchases.ArrivedLine> lines) {
    for (var line : lines)
      if (received
              .getOrDefault(line.lineId(), BigDecimal.ZERO)
              .compareTo(line.expectedReceived())
          != 0) throw Refusal.conflict("Goods were received meanwhile");
  }

  private static List<ReceivedGoods> came(
      Map<Long, OrderedGoods> ordered, List<Purchases.ArrivedLine> lines) {
    List<ReceivedGoods> came = new ArrayList<>();
    for (int i = 0; i < lines.size(); i++) {
      var line = lines.get(i);
      String at = "lines[" + i + "].";
      var goods = ordered.get(line.lineId());
      if (lines.subList(0, i).stream()
          .anyMatch(
              other -> other.lineId() == line.lineId() && other.lot().sameAs(line.lot())))
        throw Refusal.field(at + "lineId", "This item and lot are already on another line");
      came.add(
          new ReceivedGoods(
              at,
              goods,
              within(
                  at + "baseQuantity",
                  () -> StockRules.quantity(line.baseQuantity(), goods.fractional())),
              line.lot()));
    }
    return came;
  }

  /**
   * The lot what came is in, for a product with lots; one without may be told of none. {@code
   * LotRules} calls the code of a lot {@code code}: a line calls it {@code lotCode}.
   */
  Optional<LotRules.Identity> lot(LocalDate today) {
    var product = goods.product();
    if (product.stockTracked && product.lotsTracked)
      try {
        return Optional.of(LotRules.identity(typed.code(), typed.expiresOn(), today));
      } catch (Refusal refused) {
        Map<String, String> errors = new HashMap<>();
        refused
            .errors()
            .forEach(
                (field, message) ->
                    errors.put(at + (field.equals("code") ? "lotCode" : field), message));
        throw Refusal.fields(errors);
      }
    if (typed.isNone()) return Optional.empty();
    Map<String, String> errors = new HashMap<>();
    if (!typed.code().isEmpty()) errors.put(at + "lotCode", Production.NO_LOTS);
    if (typed.expiresOn() != null) errors.put(at + "expiresOn", Production.NO_LOTS);
    throw Refusal.fields(errors);
  }
}
