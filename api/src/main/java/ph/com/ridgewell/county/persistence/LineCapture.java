package ph.com.ridgewell.county.persistence;

import java.math.BigDecimal;
import ph.com.ridgewell.county.domain.PurchaseRules;

/**
 * The one place a line's captured fields are written: the product's name, its variant's label, the
 * selling unit with its name, whether it takes fractions, what it contains of which base unit, and
 * its price, as they were then (ADR 0012). Nothing updates them. A purchase line's unit is the one it
 * is bought in, and its price what that costs.
 */
final class LineCapture {
  private LineCapture() {}

  /** A line of an order being placed; the order's id is set once it has one. */
  static OrderLine placed(long tenantId, Pricing.PricedLine p) {
    var line = new OrderLine();
    line.tenantId = tenantId;
    line.sellingUnitId = p.sellingUnit().id();
    line.productId = p.product().id;
    line.productName = p.product().name;
    line.variantLabel = p.sellingUnit().variantLabel();
    line.unitName = p.sellingUnit().unit();
    line.fractional = p.sellingUnit().fractional();
    line.contains = p.sellingUnit().contains();
    line.baseUnitName = p.baseUnitName();
    line.quantity = p.quantity();
    line.price = p.price();
    line.total = p.total();
    return line;
  }

  static QuoteLine quoted(Quote quote, Pricing.PricedLine p) {
    var line = new QuoteLine();
    line.tenantId = quote.tenantId;
    line.quoteId = quote.id;
    line.sellingUnitId = p.sellingUnit().id();
    line.productId = p.product().id;
    line.productName = p.product().name;
    line.variantLabel = p.sellingUnit().variantLabel();
    line.unitName = p.sellingUnit().unit();
    line.fractional = p.sellingUnit().fractional();
    line.contains = p.sellingUnit().contains();
    line.baseUnitName = p.baseUnitName();
    line.quantity = p.quantity();
    line.price = p.price();
    line.total = p.total();
    return line;
  }

  /** The order's line for a line of the quote it accepts: what was offered, not today's catalog. */
  static OrderLine accepted(SalesOrder order, QuoteLine from) {
    var line = new OrderLine();
    line.tenantId = from.tenantId;
    line.orderId = order.id;
    line.sellingUnitId = from.sellingUnitId;
    line.productId = from.productId;
    line.productName = from.productName;
    line.variantLabel = from.variantLabel;
    line.unitName = from.unitName;
    line.fractional = from.fractional;
    line.contains = from.contains;
    line.baseUnitName = from.baseUnitName;
    line.quantity = from.quantity;
    line.price = from.price;
    line.total = from.total;
    return line;
  }

  /** A report's line for a line of the order; the report's id is set once it has one. */
  static DiscrepancyLine received(OrderLine from, BigDecimal received, BigDecimal shortfall) {
    var line = new DiscrepancyLine();
    line.tenantId = from.tenantId;
    line.sellingUnitId = from.sellingUnitId;
    line.productId = from.productId;
    line.productName = from.productName;
    line.variantLabel = from.variantLabel;
    line.unitName = from.unitName;
    line.fractional = from.fractional;
    line.contains = from.contains;
    line.orderedQuantity = from.quantity;
    line.receivedQuantity = received;
    line.price = from.price;
    line.shortfallTotal = shortfall;
    return line;
  }

  /** A line of a purchase order's draft; the purchase order's id is set once it has one. */
  static PurchaseOrderLine purchased(
      Product product,
      ProductVariant variant,
      Unit base,
      Unit unit,
      int contains,
      BigDecimal quantity,
      BigDecimal cost) {
    var line = new PurchaseOrderLine();
    line.tenantId = product.tenantId;
    line.variantId = variant.id;
    line.productName = product.name;
    line.variantLabel = variant.label;
    line.unitId = unit.id;
    line.unitName = unit.name;
    line.fractional = unit.fractional;
    line.contains = contains;
    line.baseUnitName = base.name;
    line.quantity = quantity;
    line.cost = cost;
    line.total = PurchaseRules.lineTotal(cost, quantity);
    return line;
  }
}
