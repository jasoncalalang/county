package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import ph.com.ridgewell.county.domain.Money;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.UnitRules;

/** Prices submitted lines for a reseller; shared by placing an order and creating a quote. */
@ApplicationScoped
public class Pricing {
  @Inject SellingUnits sellingUnits;

  /**
   * A submitted line priced for a reseller: the product and the selling unit as read under the
   * product's lock, the name of the product's base unit, and the code of the line's unit if it has
   * one.
   */
  record PricedLine(
      int index,
      Product product,
      Results.SellingUnit sellingUnit,
      String baseUnitName,
      String code,
      BigDecimal quantity,
      BigDecimal price,
      BigDecimal total) {
    /** The quantity in the product's base unit, as the order line's own column computes it. */
    BigDecimal baseQuantity() {
      return quantity.multiply(BigDecimal.valueOf(sellingUnit.contains()));
    }
  }

  record Priced(List<PricedLine> lines, BigDecimal total) {}

  /** A submitted line, where it was, and what it names. */
  private record Named(int index, Requests.Line line, SellingUnits.Item item) {
    Refusal refusal(String field, String message) {
      return Refusal.field("lines[" + index + "]." + field, message);
    }
  }

  /**
   * Prices lines for a reseller at today's prices: the reseller's tier price for the selling unit
   * where one is set, else its own. Share-locks each product in ascending id order, which guards
   * its selling units and their tier prices too, so call it after the reseller and business locks
   * (ADR 0013). Refuses an item named twice, one no longer sold, and a fraction of a unit sold
   * whole; a field error names the line as submitted. Each line is rounded half up to centavos and
   * the total is their sum (ADR 0017). The lines come back by product, then by selling unit.
   */
  Priced price(Reseller reseller, List<Requests.Line> submitted) {
    var named = named(reseller.tenantId, submitted);
    Map<Long, Product> products = locked(reseller.tenantId, named);
    // After the locks: a price, or a selling unit retired, by an edit that was waited for.
    var sold = sellingUnits.of(reseller.tenantId, products.keySet());
    var codes =
        sellingUnits.codes(
            reseller.tenantId, named.stream().map(n -> n.item().sellingUnitId()).toList());
    List<PricedLine> lines = new ArrayList<>();
    BigDecimal total = new BigDecimal("0.00");
    for (var each : named) {
      long product = each.item().productId();
      var line =
          priced(
              reseller,
              each,
              products.get(product),
              sold.get(product),
              codes.get(each.item().sellingUnitId()));
      total = total.add(line.total());
      if (total.compareTo(Money.MAXIMUM) > 0)
        throw Refusal.field("lines", "Order total is too large");
      lines.add(line);
    }
    return new Priced(lines, total);
  }

  /** What each line names, by product and then by selling unit. */
  private List<Named> named(long tenantId, List<Requests.Line> submitted) {
    Set<Long> seen = new HashSet<>();
    List<Named> named = new ArrayList<>();
    for (int i = 0; i < submitted.size(); i++) {
      var line = submitted.get(i);
      var each = new Named(i, line, sellingUnits.resolve(tenantId, line.item()));
      if (!seen.add(each.item().sellingUnitId()))
        throw each.refusal("sellingUnitId", "This item is already on another line");
      named.add(each);
    }
    named.sort(
        Comparator.comparing((Named n) -> n.item().productId())
            .thenComparing(n -> n.item().sellingUnitId()));
    return named;
  }

  /** The products, share-locked in ascending id order: a stable order avoids deadlocks. */
  private static Map<Long, Product> locked(long tenantId, List<Named> named) {
    var ids = new TreeSet<Long>();
    for (var each : named) ids.add(each.item().productId());
    Map<Long, Product> products = new HashMap<>();
    for (long id : ids)
      products.put(
          id, Product.inTenant(tenantId, id, PESSIMISTIC_READ).orElseThrow(Refusal::notFound));
    return products;
  }

  private static PricedLine priced(
      Reseller reseller,
      Named each,
      Product product,
      List<Results.SellingUnit> sold,
      String code) {
    var sellingUnit =
        sold.stream()
            .filter(s -> s.id() == each.item().sellingUnitId())
            .findFirst()
            .orElseThrow(Refusal::notFound);
    BigDecimal quantity = each.line().quantity();
    String field = each.line().item().field();
    if (!product.active) throw each.refusal(field, product.name + " is no longer available");
    if (!sellingUnit.active())
      throw each.refusal(
          field, product.name + " by the " + sellingUnit.unit() + " is no longer available");
    if (!UnitRules.allows(sellingUnit.fractional(), quantity))
      throw each.refusal(
          "quantity",
          product.name + " is sold by the " + sellingUnit.unit() + ", so enter a whole number");
    BigDecimal price = price(reseller, sellingUnit);
    final BigDecimal total;
    try {
      total = Money.line(price, quantity);
    } catch (IllegalArgumentException e) {
      throw each.refusal("quantity", e.getMessage());
    }
    return new PricedLine(
        each.index(),
        product,
        sellingUnit,
        sold.getFirst().unit(),
        code,
        quantity,
        price,
        total);
  }

  /** The reseller's tier price for the selling unit, else its own. */
  private static BigDecimal price(Reseller reseller, Results.SellingUnit sellingUnit) {
    if (reseller.priceTierId == null) return sellingUnit.price();
    return SellingUnitTierPrice.of(reseller.tenantId, sellingUnit.id(), reseller.priceTierId)
        .map(t -> t.price)
        .orElse(sellingUnit.price());
  }
}
