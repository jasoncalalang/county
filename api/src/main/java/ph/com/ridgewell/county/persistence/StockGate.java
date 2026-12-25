package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.domain.VariantRules;

/**
 * The stock gate of a placement (ADR 0023): the lines of a variant of a tracked product may not
 * together want more than is available of it. {@link #hold} takes the levels, the last locks of
 * the transaction; {@link #check} decides once the other gates have let the order through, so a
 * figure is shown only to an order that would otherwise be taken.
 */
@ApplicationScoped
class StockGate {
  @Inject StockLevels levels;

  /** What a line, by its place among those submitted, wants of a variant. */
  record Wanted(
      int index,
      long variantId,
      String name,
      String unitName,
      String baseUnitName,
      int contains,
      boolean fractional,
      BigDecimal baseQuantity) {
    private static Wanted of(Pricing.PricedLine line) {
      var sold = line.sellingUnit();
      return new Wanted(
          line.index(),
          sold.variantId(),
          VariantRules.named(line.product().name, sold.variantLabel()),
          sold.unit(),
          line.baseUnitName(),
          sold.contains(),
          sold.fractional(),
          line.baseQuantity());
    }

    private StockRules.Wanted ofVariant() {
      return new StockRules.Wanted(unitName, contains, fractional, baseQuantity);
    }
  }

  /** The lines that need stock, and what is on hand of their variants, held until the commit. */
  record Held(long tenantId, List<Wanted> wanted, Map<Long, BigDecimal> onHand) {}

  /**
   * Holds the levels of the tracked variants among these lines. Their products are locked, so
   * which of them are tracked is final.
   */
  Held hold(long tenantId, Pricing.Priced priced) {
    var wanted =
        priced.lines().stream().filter(l -> l.product().stockTracked).map(Wanted::of).toList();
    Map<Long, BigDecimal> onHand = new HashMap<>();
    if (!wanted.isEmpty())
      for (var level :
          levels.held(tenantId, wanted.stream().map(Wanted::variantId).distinct().toList()))
        onHand.put(level.variantId, level.onHand);
    return new Held(tenantId, wanted, onHand);
  }

  /**
   * Refuses the order when it wants more of a variant than is available, naming every line of that
   * variant. What open orders hold is read here, in a statement after the locks.
   */
  void check(Held held) {
    if (held.wanted().isEmpty()) return;
    var committed = levels.committed(held.tenantId(), held.onHand().keySet());
    var byVariant = held.wanted().stream().collect(Collectors.groupingBy(Wanted::variantId));
    Map<String, String> shortLines = new HashMap<>();
    byVariant.forEach(
        (variant, lines) -> {
          var available =
              StockRules.available(
                  held.onHand().get(variant), committed.getOrDefault(variant, BigDecimal.ZERO));
          var wanted = lines.stream().map(Wanted::ofVariant).toList();
          var one = lines.getFirst();
          var shortage = StockRules.shortage(available, wanted, one.baseUnitName());
          if (shortage.isPresent())
            for (var line : lines)
              shortLines.put(
                  "lines[" + line.index() + "].quantity", message(shortage.get(), one));
        });
    if (!shortLines.isEmpty()) throw Refusal.fields(shortLines);
  }

  /** What the reseller reads beside a line of a variant that is short. */
  private static String message(StockRules.Shortage shortage, Wanted line) {
    String left = shown(shortage.left());
    return switch (shortage.kind()) {
      case OUT_OF_STOCK -> line.name() + " is out of stock";
      case TOGETHER ->
          "These lines need "
              + shown(shortage.needed())
              + " "
              + shortage.unit()
              + " of "
              + line.name()
              + "; "
              + left
              + " are left";
      case SOME_LEFT -> "Only " + left + " " + shortage.unit() + " of " + line.name() + " left";
      case UNIT_TOO_BIG ->
          "Only "
              + left
              + " "
              + shortage.unit()
              + " of "
              + line.name()
              + " left: not enough for one "
              + line.unitName();
    };
  }

  private static String shown(BigDecimal quantity) {
    return Quantity.wire(quantity).toPlainString();
  }
}
