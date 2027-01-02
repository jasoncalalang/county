package ph.com.ridgewell.county.api;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/**
 * ADR 0022's table of who may call what, pinned: one row for every operation outside a reseller's
 * {@code /api/order/{token}} but {@link #WEBHOOK}, as {@code "VERB path"} with no leading slash. A new operation has to
 * be added here, with the level its plan states, before the build passes.
 */
final class AccessTable {
  private AccessTable() {}

  /** The one operation that nobody signs in for and no link opens (plan PI17, 3.8). */
  static final String WEBHOOK = "POST webhooks/paymongo/{hook}";

  static final Map<String, Access> LEVELS = levels();

  private static Map<String, Access> levels() {
    Map<String, Access> levels = new LinkedHashMap<>();
    for (String operation :
        new String[] {"GET me", "POST tenants", "GET settings/preview", "GET invitations", "POST invitations/{id}/accept"})
      levels.put(operation, Access.SIGNED_IN);
    for (String operation :
        new String[] {
          "GET orders",
          "GET orders/counts",
          "GET orders/{id}",
          "POST orders/{id}/confirm",
          "POST orders/{id}/cancel",
          "POST orders/{id}/deliver",
          "POST orders/{id}/mark-paid",
          "GET discrepancies",
          "GET orders/{id}/discrepancy",
          "POST orders/{id}/discrepancy",
          "POST orders/{id}/discrepancy/approve",
          "POST orders/{id}/discrepancy/decline",
          "GET quotes",
          "GET quotes/counts",
          "POST quotes",
          "GET quotes/{id}",
          "POST quotes/{id}/send",
          "POST quotes/{id}/cancel",
          "GET production-run",
          "POST production-runs",
          "GET production-runs",
          "GET production-runs/{id}",
          "GET products",
          "GET products/{id}/stock",
          "GET products/{id}/variants/{variantId}/recipe",
          "GET stock",
          "GET stock/{variantId}/open-orders",
          "GET stock/{variantId}/movements",
          "POST stock/{variantId}/adjustments",
          "POST stock/{variantId}/counts",
          "GET stock/{variantId}/lots",
          "POST stock/{variantId}/lots",
          "POST stock/{variantId}/sorts",
          "GET orders/{id}/lots",
          "GET lots/expiring",
          "GET lots/{lotId}",
          "GET lots/{lotId}/movements",
          "POST lots/{lotId}/removals",
          "POST lots/{lotId}/counts",
          "GET price-tiers",
          "GET resellers",
          "POST resellers",
          "POST resellers/{id}/reissue-link",
          "GET settings",
          "GET receiving",
          "GET receiving/{purchaseOrderId}",
          "POST receiving/{purchaseOrderId}/receipts",
          "GET branches",
          "POST stock/transfers",
          "GET stock/transfers",
          "POST resellers/{id}/payments",
          "GET resellers/{id}/payments",
          "GET resellers/{id}/receivable",
          "POST orders/{id}/credit",
          "POST orders/{id}/online-payment/check",
          "GET notifications",
          "GET notifications/count",
          "POST notifications/read",
          "GET notifications/settings",
          "PUT notifications/settings",
          "POST resellers/{id}/sms/stop"
        }) levels.put(operation, Access.MEMBER);
    for (String operation :
        new String[] {
          "POST products",
          "POST products/not-for-sale",
          "PUT products/{id}/variants/{variantId}/recipe",
          "DELETE products/{id}/variants/{variantId}/recipe",
          "PUT products/{id}",
          "POST price-tiers",
          "PUT price-tiers/{id}",
          "GET price-tiers/{id}/prices",
          "PUT resellers/{id}/price-tier",
          "PUT resellers/{id}",
          "POST resellers/{id}/block",
          "POST resellers/{id}/unblock",
          "PUT settings",
          "PUT settings/order-window",
          "GET staff",
          "POST staff/invitations",
          "DELETE staff/invitations/{id}",
          "DELETE staff/{id}",
          "GET audit-log",
          "GET settings/delivery-calendar",
          "PUT settings/delivery-calendar/cutoffs",
          "PUT settings/delivery-calendar/blackouts/{date}",
          "DELETE settings/delivery-calendar/blackouts/{date}",
          "PUT resellers/{id}/delivery-days",
          "GET exports/orders",
          "GET exports/sales-by-reseller",
          "GET exports/sales-by-product",
          "GET exports/sales-by-date",
          "GET resellers/{id}/statement",
          "POST imports/products",
          "POST imports/resellers",
          "GET units",
          "POST units",
          "PUT units/{id}",
          "POST products/{id}/variants",
          "PUT products/{id}/variants/{variantId}",
          "POST products/{id}/stock-tracking/start",
          "POST products/{id}/stock-tracking/stop",
          "POST products/{id}/lot-tracking/start",
          "POST products/{id}/lot-tracking/stop",
          "PUT lots/{lotId}",
          "PUT stock/{variantId}/reorder-point",
          "POST products/{id}/selling-units",
          "PUT products/{id}/selling-units/{sellingUnitId}",
          "PUT products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}",
          "DELETE products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}",
          "GET suppliers",
          "POST suppliers",
          "PUT suppliers/{id}",
          "POST purchase-orders",
          "GET purchase-orders/{id}",
          "POST purchase-orders/{id}/order",
          "POST purchase-orders/{id}/close",
          "POST purchase-orders/{id}/cancel",
          "GET purchase-orders",
          "PUT purchase-orders/{id}",
          "GET suppliers/{id}/last-lines",
          "POST branches",
          "PUT branches/{id}",
          "POST branches/{id}/close",
          "PUT resellers/{id}/branch",
          "POST payments/{id}/void",
          "GET settings/online-payments",
          "PUT settings/online-payments",
          "DELETE settings/online-payments",
          "GET settings/sms",
          "PUT settings/sms",
          "DELETE settings/sms",
          "GET sms-messages",
          "POST resellers/{id}/sms/start"
        }) levels.put(operation, Access.OWNER);
    return Map.copyOf(levels);
  }

  /** The operations at one level. */
  static Set<String> at(Access level) {
    return LEVELS.entrySet().stream()
        .filter(e -> e.getValue() == level)
        .map(Map.Entry::getKey)
        .collect(java.util.stream.Collectors.toUnmodifiableSet());
  }

  /** The table's row for an operation of the contract: {@code get /api/orders/{id}} is {@code GET orders/{id}}. */
  static String keyOf(String verb, String contractPath) {
    return verb.toUpperCase() + " " + contractPath.replaceFirst("^/api/", "");
  }

  /** The query string a read needs to be a valid request, or none. */
  static String validQuery(String operation) {
    if (operation.equals("GET production-run")) return "?date=2026-12-03";
    if (operation.startsWith("GET exports/") || operation.equals("GET resellers/{id}/statement"))
      return "?from=2026-12-01&to=2026-12-31";
    return "";
  }

  /**
   * A body the operation accepts, for a caller who is allowed to send it. Its ids are 1: a walk over
   * the ids of a business puts them in their place.
   */
  static String validBody(String operation) {
    String business = "{\"name\":\"Walk\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3]}";
    String product = "{\"name\":\"Walk product\",\"unitId\":1,\"price\":120}";
    String tier = "{\"name\":\"Walk tier\"}";
    String reseller = "{\"name\":\"Walk reseller\",\"mobile\":\"+639171234567\"}";
    return switch (operation) {
      case "POST tenants", "PUT settings" -> business;
      case "PUT settings/online-payments" -> OnlineApi.body(OnlineApi.testKey('w'));
      case "PUT settings/sms" -> SmsApi.body(FakeSemaphore.key('w'), "WALK");
      case "POST notifications/read" -> "{\"upTo\":1}";
      case "PUT notifications/settings" -> "{\"email\":true}";
      case "PUT settings/order-window" -> "{\"restrictedDays\":[]}";
      case "PUT settings/delivery-calendar/cutoffs" -> "{\"cutoffs\":[]}";
      case "PUT resellers/{id}/delivery-days" -> "{\"deliveryDays\":[]}";
      case "POST products" -> product;
      case "POST products/not-for-sale" -> "{\"unitId\":1,\"name\":\"Walk ingredient\"}";
      case "PUT products/{id}" -> "{\"name\":\"Walk product\",\"unitId\":1}";
      case "POST price-tiers", "PUT price-tiers/{id}" -> tier;
      case "PUT products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}" ->
          "{\"price\":100}";
      case "PUT resellers/{id}/branch" -> "{\"branchId\":1}";
      case "PUT resellers/{id}/price-tier" -> "{\"priceTierId\":1}";
      case "POST resellers", "PUT resellers/{id}" -> reseller;
      case "POST staff/invitations" -> "{\"email\":\"walk.invite@gmail.com\"}";
      case "POST orders/{id}/deliver" -> "{\"paid\":true}";
      case "POST quotes" ->
          "{\"resellerId\":1,\"lines\":[{\"sellingUnitId\":1,\"quantity\":1}],\"note\":\"\","
              + "\"expiresOn\":\"2030-01-01\"}";
      case "POST orders/{id}/discrepancy" ->
          "{\"lines\":[{\"sellingUnitId\":1,\"receivedQuantity\":1}],\"note\":\"\","
              + "\"idempotencyKey\":\""
              + UUID.randomUUID()
              + "\"}";
      case "POST units" -> "{\"name\":\"Walk unit\",\"fractional\":false}";
      case "PUT units/{id}" -> "{\"name\":\"Walked unit\",\"active\":true}";
      case "POST products/{id}/variants" -> "{\"label\":\"Walk 500 g\",\"price\":220}";
      case "PUT products/{id}/variants/{variantId}/recipe" ->
          "{\"yield\":48,\"lines\":[{\"ingredientVariantId\":1,\"quantity\":10}]}";
      case "PUT products/{id}/variants/{variantId}" -> "{\"label\":\"Walk 1 kg\",\"active\":true}";
      case "POST products/{id}/stock-tracking/start" ->
          "{\"counts\":["
              + StockApi.at(1, "{\"variantId\":1,\"counted\":5,\"expectedCommitted\":0}")
              + "]}";
      case "POST production-runs" ->
          StockApi.at(1, ProductionApi.made(1, "48", UUID.randomUUID(), RecipeShop.part(1, "10")));
      case "POST stock/{variantId}/adjustments" ->
          StockApi.at(1, StockApi.adjustment("received", "5", "Walk", UUID.randomUUID()));
      case "POST stock/{variantId}/lots" ->
          StockApi.at(
              1, LotApi.receipt("received", "5", "Walk", null, "Walk", UUID.randomUUID()));
      case "POST stock/{variantId}/sorts" ->
          StockApi.at(1, LotApi.sorting("5", "Walk", null, "Walk", UUID.randomUUID()));
      case "POST lots/{lotId}/removals" ->
          StockApi.adjustment("damaged", "5", "Walk", UUID.randomUUID());
      // What the walk's lot holds once 5 were removed from its 10.
      case "POST lots/{lotId}/counts" -> StockApi.counted("5", "5", "Walk", UUID.randomUUID());
      case "PUT lots/{lotId}" -> LotApi.identity("Walk 2", "2027-02-20");
      case "PUT stock/{variantId}/reorder-point" ->
          StockApi.at(1, "{\"reorderPoint\":10}");
      case "POST stock/{variantId}/counts" ->
          StockApi.at(1, StockApi.counted("5", "0", "Walk", UUID.randomUUID()));
      case "POST stock/transfers" ->
          TransferApi.body(1, 2, UUID.randomUUID(), TransferApi.line(1, "5"));
      case "POST payments/{id}/void" -> "{\"reason\":\"Walk\"}";
      case "POST orders/{id}/credit" -> PaymentApi.creditKey(UUID.randomUUID());
      // Of today: a payment is of no later day, and not of long ago.
      case "POST resellers/{id}/payments" ->
          PaymentApi.body(
              PaymentApi.with(
                  PaymentApi.payment("100"),
                  "paidOn",
                  "\"" + LocalDate.now(ZoneId.of("Asia/Manila")) + "\""));
      case "PUT products/{id}/selling-units/{sellingUnitId}" -> "{\"price\":710,\"active\":true}";
      case "POST products/{id}/selling-units" ->
          "{\"variantId\":1,\"unitId\":1,\"contains\":6,\"price\":700}";
      case "POST branches" -> "{\"name\":\"Walk branch\"}";
      case "PUT branches/{id}" ->
          "{\"name\":\"Walked branch\",\"cutoff\":\"15:00\",\"deliveryDays\":[1,2]}";
      case "POST suppliers" -> "{\"name\":\"Walk supplier\"}";
      case "PUT suppliers/{id}" -> "{\"name\":\"Walked supplier\",\"active\":true}";
      case "POST purchase-orders" ->
          "{\"branchId\":1,\"supplierId\":1,\"lines\":[{\"variantId\":1,\"unitId\":1,\"contains\":1,"
              + "\"quantity\":10,\"cost\":5}],\"idempotencyKey\":\""
              + UUID.randomUUID()
              + "\"}";
      case "POST receiving/{purchaseOrderId}/receipts" ->
          "{\"lines\":[{\"lineId\":1,\"baseQuantity\":4,\"expectedReceived\":0}],"
              + "\"idempotencyKey\":\""
              + UUID.randomUUID()
              + "\"}";
      case "POST purchase-orders/{id}/order" -> "{\"revision\":1}";
      case "PUT purchase-orders/{id}" -> 
          "{\"supplierId\":1,\"lines\":[{\"variantId\":1,\"unitId\":1,\"contains\":1,"
              + "\"quantity\":12,\"cost\":5}]}";
      // One row whose name and number no other body here uses, and a key of its own.
      case "POST imports/products" ->
          ImportFixtures.body(
              UUID.randomUUID(), ImportFixtures.product("Walk import", 1, "120"));
      case "POST imports/resellers" ->
          ImportFixtures.body(
              UUID.randomUUID(), ImportFixtures.reseller("Walk import reseller", "09179998877"));
      default -> "{}";
    };
  }
}
