package ph.com.ridgewell.county.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.Audit.Action;

/**
 * Whether each change the API makes is in the audit log (plan PI6, A8): one row for every
 * operation of the contract that is not a {@code GET}, outside a reseller's {@code
 * /api/order/{token}}, as {@code "VERB path"} with no leading slash. A row names the actions the
 * operation records, or why it records none. A new mutation has to be added here before the build
 * passes: with its {@link Action} and the writer's call in its service, or with its reason.
 */
final class AuditTable {
  private AuditTable() {}

  /** Recorded elsewhere: {@code order_event} holds who acted on an order (W3). */
  static final String ORDER_HISTORY = "order history";

  /** Recorded elsewhere: the report holds who filed and resolved it (PI5). */
  static final String DELIVERY_REPORT = "delivery report";

  /** Recorded elsewhere: the movement names its user, its time and its reason (PI11). */
  static final String STOCK_MOVEMENT = "stock movement";

  /** Recorded elsewhere: the run names its user and its time, also when it moves no stock (PI13). */
  static final String PRODUCTION_RUN = "production run";

  /** Recorded elsewhere: the receipt names its user and its time (PI14). */
  static final String PURCHASE_RECEIPT = "purchase receipt";

  /** Recorded elsewhere: the payment, the line and the void name their user and their time (PI16). */
  static final String PAYMENT_LEDGER = "payment ledger";

  /** Recorded nowhere: how far a member has read is theirs, and changes nothing of the business (PI19). */
  static final String OWN_MARK = "a member's own mark";

  /** Recorded nowhere: what a member wants by email is theirs, and goes to nobody else (PI19). */
  static final String OWN_PREFERENCE = "a member's own preference";

  /** The operations that write an entry, and the actions each one writes. */
  static final Map<String, List<Action>> RECORDED = recorded();

  /** The operations that write no entry, and why. */
  static final Map<String, String> NOT_RECORDED = notRecorded();

  private static Map<String, List<Action>> recorded() {
    Map<String, List<Action>> rows = new LinkedHashMap<>();
    rows.put("POST products", List.of(Action.PRODUCT_CREATED));
    rows.put("POST products/not-for-sale", List.of(Action.PRODUCT_CREATED));
    rows.put("PUT products/{id}", List.of(Action.PRODUCT_UPDATED));
    rows.put("POST price-tiers", List.of(Action.PRICE_TIER_CREATED));
    rows.put("PUT price-tiers/{id}", List.of(Action.PRICE_TIER_UPDATED));
    rows.put("PUT resellers/{id}/price-tier", List.of(Action.RESELLER_TIER_CHANGED));
    rows.put("PUT resellers/{id}/branch", List.of(Action.RESELLER_BRANCH_CHANGED));
    rows.put("POST units", List.of(Action.UNIT_CREATED));
    rows.put("PUT units/{id}", List.of(Action.UNIT_UPDATED));
    rows.put("POST products/{id}/variants", List.of(Action.VARIANT_CREATED));
    rows.put("PUT products/{id}/variants/{variantId}", List.of(Action.VARIANT_UPDATED));
    rows.put("PUT products/{id}/variants/{variantId}/recipe", List.of(Action.RECIPE_SAVED));
    rows.put("DELETE products/{id}/variants/{variantId}/recipe", List.of(Action.RECIPE_REMOVED));
    rows.put("POST products/{id}/stock-tracking/start", List.of(Action.STOCK_TRACKING_STARTED));
    rows.put("POST products/{id}/stock-tracking/stop", List.of(Action.STOCK_TRACKING_STOPPED));
    rows.put("POST products/{id}/lot-tracking/start", List.of(Action.LOT_TRACKING_STARTED));
    rows.put("POST products/{id}/lot-tracking/stop", List.of(Action.LOT_TRACKING_STOPPED));
    rows.put("PUT lots/{lotId}", List.of(Action.LOT_CORRECTED));
    rows.put("PUT stock/{variantId}/reorder-point", List.of(Action.REORDER_POINT_CHANGED));
    rows.put("POST products/{id}/selling-units", List.of(Action.SELLING_UNIT_CREATED));
    rows.put(
        "PUT products/{id}/selling-units/{sellingUnitId}", List.of(Action.SELLING_UNIT_UPDATED));
    rows.put(
        "PUT products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}",
        List.of(Action.TIER_PRICE_SET));
    rows.put(
        "DELETE products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}",
        List.of(Action.TIER_PRICE_CLEARED));
    rows.put("POST resellers", List.of(Action.RESELLER_CREATED));
    rows.put("PUT resellers/{id}", List.of(Action.RESELLER_UPDATED));
    rows.put("POST resellers/{id}/block", List.of(Action.RESELLER_BLOCKED));
    rows.put("POST resellers/{id}/unblock", List.of(Action.RESELLER_UNBLOCKED));
    rows.put("POST resellers/{id}/reissue-link", List.of(Action.RESELLER_LINK_REISSUED));
    rows.put("POST resellers/{id}/sms/start", List.of(Action.RESELLER_SMS_STARTED));
    rows.put("POST resellers/{id}/sms/stop", List.of(Action.RESELLER_SMS_STOPPED));
    rows.put("PUT resellers/{id}/delivery-days", List.of(Action.RESELLER_DELIVERY_DAYS_CHANGED));
    rows.put("PUT settings", List.of(Action.SETTINGS_CHANGED));
    rows.put("POST branches", List.of(Action.BRANCH_CREATED));
    rows.put("PUT branches/{id}", List.of(Action.BRANCH_UPDATED));
    rows.put("POST branches/{id}/close", List.of(Action.BRANCH_CLOSED));
    rows.put("PUT settings/order-window", List.of(Action.ORDER_WINDOW_CHANGED));
    rows.put("PUT settings/online-payments", List.of(Action.ONLINE_PAYMENTS_CONNECTED));
    rows.put("DELETE settings/online-payments", List.of(Action.ONLINE_PAYMENTS_DISCONNECTED));
    rows.put("PUT settings/sms", List.of(Action.SMS_CONNECTED));
    rows.put("DELETE settings/sms", List.of(Action.SMS_DISCONNECTED));
    rows.put("PUT settings/delivery-calendar/cutoffs", List.of(Action.DAY_CUTOFFS_CHANGED));
    rows.put(
        "PUT settings/delivery-calendar/blackouts/{date}", List.of(Action.DELIVERY_BLACKOUT_SET));
    rows.put(
        "DELETE settings/delivery-calendar/blackouts/{date}",
        List.of(Action.DELIVERY_BLACKOUT_REMOVED));
    rows.put("POST staff/invitations", List.of(Action.STAFF_INVITED));
    rows.put("DELETE staff/invitations/{id}", List.of(Action.STAFF_INVITATION_CANCELLED));
    rows.put("POST invitations/{id}/accept", List.of(Action.STAFF_JOINED));
    rows.put("DELETE staff/{id}", List.of(Action.STAFF_REMOVED, Action.STAFF_INVITATION_CANCELLED));
    rows.put("POST quotes", List.of(Action.QUOTE_CREATED));
    rows.put("POST quotes/{id}/send", List.of(Action.QUOTE_SENT));
    rows.put("POST quotes/{id}/cancel", List.of(Action.QUOTE_CANCELLED));
    // One entry for each row created, as a single create writes it (plan PI8).
    rows.put("POST imports/products", List.of(Action.PRODUCT_CREATED));
    rows.put("POST imports/resellers", List.of(Action.RESELLER_CREATED));
    rows.put("POST suppliers", List.of(Action.SUPPLIER_CREATED));
    rows.put("PUT suppliers/{id}", List.of(Action.SUPPLIER_UPDATED));
    rows.put("POST purchase-orders", List.of(Action.PURCHASE_ORDER_CREATED));
    rows.put("POST purchase-orders/{id}/order", List.of(Action.PURCHASE_ORDER_ORDERED));
    rows.put("POST purchase-orders/{id}/close", List.of(Action.PURCHASE_ORDER_CLOSED));
    rows.put("POST purchase-orders/{id}/cancel", List.of(Action.PURCHASE_ORDER_CANCELLED));
    rows.put("PUT purchase-orders/{id}", List.of(Action.PURCHASE_ORDER_UPDATED));
    return Map.copyOf(rows);
  }

  private static Map<String, String> notRecorded() {
    Map<String, String> rows = new LinkedHashMap<>();
    rows.put("POST orders/{id}/confirm", ORDER_HISTORY);
    rows.put("POST orders/{id}/cancel", ORDER_HISTORY);
    rows.put("POST orders/{id}/deliver", ORDER_HISTORY);
    rows.put("POST orders/{id}/mark-paid", ORDER_HISTORY);
    rows.put("POST orders/{id}/discrepancy", DELIVERY_REPORT);
    rows.put("POST orders/{id}/discrepancy/approve", DELIVERY_REPORT);
    rows.put("POST orders/{id}/discrepancy/decline", DELIVERY_REPORT);
    rows.put("POST stock/{variantId}/adjustments", STOCK_MOVEMENT);
    rows.put("POST stock/{variantId}/counts", STOCK_MOVEMENT);
    rows.put("POST stock/{variantId}/lots", STOCK_MOVEMENT);
    rows.put("POST stock/{variantId}/sorts", STOCK_MOVEMENT);
    rows.put("POST stock/transfers", STOCK_MOVEMENT);
    rows.put("POST lots/{lotId}/removals", STOCK_MOVEMENT);
    rows.put("POST lots/{lotId}/counts", STOCK_MOVEMENT);
    rows.put("POST production-runs", PRODUCTION_RUN);
    rows.put("POST receiving/{purchaseOrderId}/receipts", PURCHASE_RECEIPT);
    rows.put("POST resellers/{id}/payments", PAYMENT_LEDGER);
    rows.put("POST payments/{id}/void", PAYMENT_LEDGER);
    rows.put("POST orders/{id}/credit", PAYMENT_LEDGER);
    rows.put(AccessTable.WEBHOOK, PAYMENT_LEDGER);
    rows.put("POST orders/{id}/online-payment/check", PAYMENT_LEDGER);
    rows.put("POST notifications/read", OWN_MARK);
    rows.put("PUT notifications/settings", OWN_PREFERENCE);
    rows.put(
        "POST tenants",
        "creates the business: business.owner_user_id records who, and there is no log before it");
    return Map.copyOf(rows);
  }
}
