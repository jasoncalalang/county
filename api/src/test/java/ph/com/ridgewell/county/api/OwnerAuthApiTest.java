package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * Deny by default: every owner operation in the contract, that is everything outside a reseller's
 * {@code /api/order/{token}} but the one PayMongo calls, answers 401 to a caller with no credential.
 */
@QuarkusTest
class OwnerAuthApiTest {
  private static final List<String> VERBS = List.of("get", "post", "put", "patch", "delete");

  /** The operations that moved out of {@code OwnerResource}, and the settings ones it keeps. */
  private static final Set<String> NAMED =
      Set.of(
          "get /api/products",
          "post /api/products",
          "post /api/products/not-for-sale",
          "get /api/products/{id}/variants/{variantId}/recipe",
          "put /api/products/{id}/variants/{variantId}/recipe",
          "delete /api/products/{id}/variants/{variantId}/recipe",
          "put /api/products/{id}",
          "get /api/stock",
          "get /api/stock/{variantId}/open-orders",
          "get /api/stock/{variantId}/movements",
          "post /api/stock/{variantId}/adjustments",
          "post /api/stock/{variantId}/counts",
          "put /api/stock/{variantId}/reorder-point",
          "post /api/stock/transfers",
          "get /api/stock/transfers",
          "get /api/stock/{variantId}/lots",
          "post /api/stock/{variantId}/lots",
          "post /api/stock/{variantId}/sorts",
          "get /api/orders/{id}/lots",
          "get /api/lots/expiring",
          "get /api/lots/{lotId}",
          "put /api/lots/{lotId}",
          "get /api/lots/{lotId}/movements",
          "post /api/lots/{lotId}/removals",
          "post /api/lots/{lotId}/counts",
          "get /api/products/{id}/stock",
          "post /api/products/{id}/stock-tracking/start",
          "post /api/products/{id}/stock-tracking/stop",
          "post /api/products/{id}/lot-tracking/start",
          "post /api/products/{id}/lot-tracking/stop",
          "get /api/production-run",
          "post /api/production-runs",
          "get /api/production-runs",
          "get /api/production-runs/{id}",
          "get /api/price-tiers",
          "post /api/price-tiers",
          "put /api/price-tiers/{id}",
          "get /api/price-tiers/{id}/prices",
          "put /api/resellers/{id}/price-tier",
          "get /api/orders/counts",
          "get /api/quotes",
          "get /api/notifications",
          "get /api/notifications/count",
          "post /api/notifications/read",
          "get /api/notifications/settings",
          "put /api/notifications/settings",
          "get /api/quotes/counts",
          "post /api/quotes",
          "get /api/quotes/{id}",
          "post /api/quotes/{id}/send",
          "post /api/quotes/{id}/cancel",
          "get /api/settings",
          "put /api/settings",
          "get /api/settings/preview",
          "get /api/settings/online-payments",
          "put /api/settings/online-payments",
          "delete /api/settings/online-payments",
          "get /api/settings/sms",
          "put /api/settings/sms",
          "delete /api/settings/sms",
          "get /api/sms-messages",
          "post /api/resellers/{id}/sms/start",
          "post /api/resellers/{id}/sms/stop",
          "get /api/staff",
          "post /api/staff/invitations",
          "delete /api/staff/invitations/{id}",
          "delete /api/staff/{id}",
          "get /api/invitations",
          "post /api/invitations/{id}/accept",
          "get /api/audit-log",
          "get /api/settings/delivery-calendar",
          "put /api/settings/delivery-calendar/cutoffs",
          "put /api/settings/delivery-calendar/blackouts/{date}",
          "delete /api/settings/delivery-calendar/blackouts/{date}",
          "put /api/resellers/{id}/delivery-days",
          "get /api/exports/orders",
          "get /api/exports/sales-by-reseller",
          "get /api/exports/sales-by-product",
          "get /api/exports/sales-by-date",
          "get /api/resellers/{id}/statement",
          "post /api/resellers/{id}/payments",
          "get /api/resellers/{id}/payments",
          "get /api/resellers/{id}/receivable",
          "post /api/payments/{id}/void",
          "post /api/orders/{id}/credit",
          "post /api/orders/{id}/online-payment/check",
          "post /api/imports/products",
          "post /api/imports/resellers",
          "get /api/suppliers",
          "post /api/suppliers",
          "put /api/suppliers/{id}",
          "post /api/purchase-orders",
          "get /api/purchase-orders/{id}",
          "post /api/purchase-orders/{id}/order",
          "post /api/purchase-orders/{id}/close",
          "post /api/purchase-orders/{id}/cancel",
          "get /api/purchase-orders",
          "put /api/purchase-orders/{id}",
          "get /api/suppliers/{id}/last-lines",
          "get /api/receiving",
          "get /api/receiving/{purchaseOrderId}",
          "post /api/receiving/{purchaseOrderId}/receipts",
          "get /api/branches",
          "post /api/branches",
          "put /api/branches/{id}",
          "post /api/branches/{id}/close",
          "put /api/resellers/{id}/branch",
          "get /api/units",
          "post /api/units",
          "put /api/units/{id}",
          "post /api/products/{id}/variants",
          "put /api/products/{id}/variants/{variantId}",
          "post /api/products/{id}/selling-units",
          "put /api/products/{id}/selling-units/{sellingUnitId}",
          "put /api/products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}",
          "delete /api/products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}");

  /** Every owner operation in the contract, as "verb path". */
  @SuppressWarnings("unchecked")
  private static List<String> ownerOperations() {
    Map<String, Map<String, Object>> paths =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getMap("paths");
    List<String> operations = new ArrayList<>();
    for (var path : paths.entrySet()) {
      if (path.getKey().startsWith("/api/order/{token}")) continue;
      for (String verb : VERBS)
        if (path.getValue().containsKey(verb)) operations.add(verb + " " + path.getKey());
    }
    return operations;
  }

  /**
   * Plan PI17, 3.8: this guard let no operation outside a link be open. One is now, which a
   * signature opens: to a caller with none it is the 404 of no such endpoint.
   */
  @Test
  void everyOwnerOperationAnswers401WithoutATokenAndTheOneOfPayMongoA404() {
    List<String> operations = new ArrayList<>(ownerOperations());
    assertTrue(operations.remove("post /api/webhooks/paymongo/{hook}"), "no webhook");
    given()
        .basePath("")
        .contentType("application/json")
        .body("{}")
        .post("/api/webhooks/paymongo/" + "A".repeat(22))
        .then()
        .statusCode(404)
        .contentType("application/problem+json");
    assertTrue(
        new TreeSet<>(operations).containsAll(NAMED),
        "The walk must reach the moved operations; found " + operations);
    List<String> notRefused = new ArrayList<>();
    for (String operation : operations) {
      String[] parts = operation.split(" ");
      String url = parts[1].replaceAll("\\{[^}]+}", "1");
      int status =
          given()
              .basePath("")
              .contentType("application/json")
              .body("{}")
              .request(parts[0].toUpperCase(), url)
              .statusCode();
      if (status != 401) notRefused.add(operation + " -> " + status);
    }
    assertEquals(List.of(), notRefused);
  }
}
