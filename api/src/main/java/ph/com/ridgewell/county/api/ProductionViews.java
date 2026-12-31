package ph.com.ridgewell.county.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of what there is to make and of what was made. */
final class ProductionViews {
  private ProductionViews() {}

  static Views.ProductionRun run(Results.ProductionRun run) {
    return new Views.ProductionRun(
        run.date().toString(),
        run.lines().stream().map(ProductionViews::line).toList(),
        run.ingredients().stream().map(ProductionViews::ingredient).toList(),
        run.unconfirmedCount());
  }

  private static Views.ProductionLine line(Results.ProductionLine l) {
    return new Views.ProductionLine(
        l.productId(),
        l.productName(),
        l.variantId(),
        l.variantLabel(),
        l.unit(),
        Quantity.wire(l.quantity()),
        known(l.made()),
        known(l.left()),
        l.orderCount(),
        l.recipe(),
        known(l.onHand()),
        known(l.expired()));
  }

  private static Views.ProductionIngredient ingredient(Results.ProductionIngredient i) {
    return new Views.ProductionIngredient(
        i.variantId(),
        i.productId(),
        i.productName(),
        i.variantLabel(),
        i.unit(),
        Quantity.wire(i.needed()),
        known(i.onHand()),
        known(i.expired()),
        known(i.shortBy()));
  }

  static Views.ProductionRecordRow row(Results.ProductionRecordRow r) {
    return new Views.ProductionRecordRow(
        r.id(),
        r.branchId(),
        WireTimes.instant(r.at()),
        day(r.forDate()),
        r.variantId(),
        r.productName(),
        r.variantLabel(),
        r.unitName(),
        Quantity.wire(r.produced()),
        r.actorName(),
        r.actorRole().wire());
  }

  static Views.ProductionRecord record(Results.ProductionRecord r) {
    return new Views.ProductionRecord(
        r.id(),
        r.branchId(),
        WireTimes.instant(r.at()),
        day(r.forDate()),
        r.variantId(),
        r.productName(),
        r.variantLabel(),
        r.unitName(),
        Quantity.wire(r.produced()),
        r.actorName(),
        r.actorRole().wire(),
        known(r.yield()),
        r.lotCode(),
        day(r.expiresOn()),
        r.lines().stream().map(ProductionViews::line).toList());
  }

  private static Views.ProductionRecordLine line(Results.ProductionRecordLine l) {
    return new Views.ProductionRecordLine(
        l.ingredientVariantId(),
        l.productName(),
        l.variantLabel(),
        l.unitName(),
        Quantity.wire(l.planned()),
        Quantity.wire(l.used()));
  }

  private static String day(LocalDate day) {
    return day == null ? null : day.toString();
  }

  private static BigDecimal known(BigDecimal quantity) {
    return quantity == null ? null : Quantity.wire(quantity);
  }
}
