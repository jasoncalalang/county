package ph.com.ridgewell.county.persistence;

/**
 * A line of a purchase order with what is known of its product now: whether it is tracked, and
 * whether its own unit takes fractions. The line keeps what the product was called.
 */
record OrderedGoods(PurchaseOrderLine line, Product product, boolean fractional) {}
