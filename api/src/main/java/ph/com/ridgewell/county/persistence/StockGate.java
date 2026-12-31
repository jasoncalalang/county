package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.domain.VariantRules;

/**
 * The stock gate of placing an order and of accepting a quote (ADR 0023): the lines of a variant of
 * a tracked product may not together want more than is available of it. {@link #hold} takes the
 * levels, the last locks of the transaction; {@link #check} decides once the other gates have let
 * the order through, so a figure is shown only to an order that would otherwise be taken.
 */
@ApplicationScoped
class StockGate {
  @Inject StockLevels levels;
  @Inject StockLots lots;

  /** What a line wants of a variant, by its place among those submitted or on the quote. */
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

    /** What the quote offered, in its words (ADR 0012), whatever the catalog says now. */
    private static Wanted of(int index, QuoteLine line, long variantId) {
      return new Wanted(
          index,
          variantId,
          VariantRules.named(line.productName, line.variantLabel),
          line.unitName,
          line.baseUnitName,
          line.contains,
          line.fractional,
          line.quantity.multiply(BigDecimal.valueOf(line.contains)));
    }

    private StockRules.Wanted ofVariant() {
      return new StockRules.Wanted(unitName, contains, fractional, baseQuantity);
    }
  }

  /** The lines of tracked variants, and the levels of those by variant, held until the commit. */
  record Held(long tenantId, List<Wanted> wanted, Map<Long, StockLevel> levels) {}

  /**
   * Holds the levels of the tracked variants among the lines of a reseller's order, at the
   * reseller's branch. Their products are locked, so which of them are tracked is final.
   */
  Held hold(Reseller reseller, Pricing.Priced priced) {
    var wanted =
        priced.lines().stream().filter(l -> l.product().stockTracked).map(Wanted::of).toList();
    return new Held(reseller.tenantId, wanted, held(reseller, variants(wanted)));
  }

  /**
   * Holds the levels of every variant among the lines of a quote, given by id: an acceptance holds
   * no product (its inserted lines only key-share lock theirs, {@code api/README.md}, lock target
   * 5), so which of them are tracked is read after their levels.
   */
  Held hold(Reseller reseller, List<QuoteLine> quoted) {
    long tenantId = reseller.tenantId;
    var variantOf = variantsOf(tenantId, quoted);
    List<Wanted> lines = new ArrayList<>();
    for (var line : quoted)
      lines.add(Wanted.of(lines.size(), line, variantOf.get(line.sellingUnitId)));
    var held = held(reseller, variants(lines));
    var tracked = levels.tracked(tenantId, held.keySet());
    return new Held(
        tenantId, lines.stream().filter(l -> tracked.contains(l.variantId())).toList(), held);
  }

  /** The variant of each selling unit on a quote, which never changes, so no lock is needed. */
  private static Map<Long, Long> variantsOf(long tenantId, List<QuoteLine> quoted) {
    var ids = quoted.stream().map(l -> l.sellingUnitId).toList();
    return SellingUnit.<SellingUnit>list("tenantId = ?1 and id in ?2", tenantId, ids).stream()
        .collect(Collectors.toMap(s -> s.id, s -> s.variantId));
  }

  private static Set<Long> variants(List<Wanted> lines) {
    return lines.stream().map(Wanted::variantId).collect(Collectors.toSet());
  }

  private Map<Long, StockLevel> held(Reseller reseller, Set<Long> variants) {
    if (variants.isEmpty()) return Map.of();
    return levels.held(reseller.tenantId, reseller.branchId, variants).stream()
        .collect(Collectors.toMap(l -> l.variantId, Function.identity()));
  }

  /**
   * Refuses the order when it wants more of a variant than is available, naming every line of that
   * variant. What open orders hold and what is expired on this day are read here, in statements
   * after the locks.
   */
  void check(Held held, LocalDate today) {
    if (held.wanted().isEmpty()) return;
    var byVariant = held.wanted().stream().collect(Collectors.groupingBy(Wanted::variantId));
    var committed = levels.committed(held.tenantId(), held.levels().values());
    var expired = lots.expired(held.tenantId(), held.levels().values(), today);
    Map<String, String> shortLines = new HashMap<>();
    byVariant.forEach(
        (variant, lines) -> {
          var level = held.levels().get(variant);
          var available =
              StockRules.available(
                  level.onHand,
                  expired.getOrDefault(level.id, BigDecimal.ZERO),
                  committed.getOrDefault(level.id, BigDecimal.ZERO));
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
              + "; only "
              + left
              + " left";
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
