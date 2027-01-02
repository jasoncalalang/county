package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.security.Authenticated;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.domain.Requests;

/**
 * Keeps the owner resources and services split by area, and every owner resource behind
 * authentication, so one class cannot grow back into the whole API.
 */
class ResourceStructureTest {
  private static final String API = "ph.com.ridgewell.county.api.";
  private static final String PERSISTENCE = "ph.com.ridgewell.county.persistence.";
  private static final java.nio.file.Path API_SOURCES =
      java.nio.file.Path.of("src/main/java/ph/com/ridgewell/county/api");

  private static Class<?> load(String name) {
    try {
      return Class.forName(name, false, ResourceStructureTest.class.getClassLoader());
    } catch (ClassNotFoundException e) {
      return null;
    }
  }

  private static List<Class<?>> resources() throws IOException {
    try (Stream<java.nio.file.Path> files = Files.list(API_SOURCES)) {
      return files
          .map(f -> f.getFileName().toString())
          .filter(n -> n.endsWith(".java"))
          .<Class<?>>map(n -> load(API + n.substring(0, n.length() - ".java".length())))
          .filter(c -> c != null && c.isAnnotationPresent(Path.class))
          .sorted(java.util.Comparator.comparing(Class::getName))
          .collect(java.util.stream.Collectors.toList());
    }
  }

  /** The operations a resource class declares, as {@code "VERB path"}; empty if it is missing. */
  private static Set<String> operations(String simpleName) {
    Class<?> resource = load(API + simpleName);
    Set<String> found = new TreeSet<>();
    if (resource == null) return found;
    for (Method m : resource.getDeclaredMethods()) {
      String verb = verb(m);
      if (verb == null) continue;
      String path = m.isAnnotationPresent(Path.class) ? m.getAnnotation(Path.class).value() : "";
      found.add(verb + " " + path);
    }
    return found;
  }

  private static String verb(Method m) {
    if (m.isAnnotationPresent(GET.class)) return "GET";
    if (m.isAnnotationPresent(POST.class)) return "POST";
    if (m.isAnnotationPresent(PUT.class)) return "PUT";
    if (m.isAnnotationPresent(DELETE.class)) return "DELETE";
    return null;
  }

  private static List<Method> publicMethods(Class<?> service) {
    return Arrays.stream(service.getDeclaredMethods())
        .filter(m -> Modifier.isPublic(m.getModifiers()))
        .toList();
  }

  private static final String TOKEN_PATH = "order/{token}";

  /** The full path of an operation, class path then method path, without slashes at the ends. */
  private static String fullPath(Class<?> resource, Method m) {
    String method = m.isAnnotationPresent(Path.class) ? m.getAnnotation(Path.class).value() : "";
    return (resource.getAnnotation(Path.class).value() + "/" + method)
        .replaceAll("/+", "/")
        .replaceAll("^/|/$", "");
  }

  private static boolean under(String path, String prefix) {
    return path.equals(prefix) || path.startsWith(prefix + "/");
  }

  /** Plan PI17, 3.8: but one, which PayMongo calls and a signature opens. */
  @Test
  void everyOperationOutsideAResellersOrderTokenPathButPayMongosIsAuthenticated()
      throws IOException {
    List<String> unauthenticated = new ArrayList<>();
    int owners = 0;
    int tokenOperations = 0;
    for (Class<?> resource : resources()) {
      String name = resource.getSimpleName();
      if (name.startsWith("Owner") && name.endsWith("Resource")) owners++;
      for (Method m : resource.getDeclaredMethods()) {
        if (verb(m) == null) continue;
        String path = fullPath(resource, m);
        if (under(path, TOKEN_PATH)) tokenOperations++;
        else if (!resource.isAnnotationPresent(Authenticated.class))
          unauthenticated.add(name + " " + verb(m) + " " + path);
      }
    }
    assertTrue(owners >= 4, "Found only " + owners + " owner resources");
    assertTrue(tokenOperations >= 12, "Found only " + tokenOperations + " reseller operations");
    assertEquals(
        List.of("PaymentWebhookResource " + AccessTable.WEBHOOK),
        unauthenticated,
        "Operations outside order/{token} without @Authenticated");
  }

  @Test
  void everyOperationOutsideAResellersOrderTokenPathDeclaresItsAccessLevelAndNoOtherDoes()
      throws IOException {
    List<String> undeclared = new ArrayList<>();
    List<String> declaredOnAReseller = new ArrayList<>();
    List<String> declaredOnAClass = new ArrayList<>();
    for (Class<?> resource : resources()) {
      if (resource.isAnnotationPresent(Requires.class))
        declaredOnAClass.add(resource.getSimpleName());
      for (Method m : resource.getDeclaredMethods()) {
        if (verb(m) == null) continue;
        String operation = resource.getSimpleName() + " " + verb(m) + " " + fullPath(resource, m);
        boolean declared = m.isAnnotationPresent(Requires.class);
        if (under(fullPath(resource, m), TOKEN_PATH)) {
          if (declared) declaredOnAReseller.add(operation);
        } else if (!declared) undeclared.add(operation);
      }
    }
    assertEquals(
        List.of("PaymentWebhookResource " + AccessTable.WEBHOOK),
        undeclared,
        "Operations with no @Requires");
    assertEquals(List.of(), declaredOnAReseller, "A link's operations take no level");
    assertEquals(List.of(), declaredOnAClass, "@Requires goes on a method, never a class");
  }

  /** The declared level of every operation outside a reseller's link, as "VERB path". */
  private static Map<String, Access> declaredLevels() throws IOException {
    Map<String, Access> levels = new TreeMap<>();
    for (Class<?> resource : resources())
      for (Method m : resource.getDeclaredMethods()) {
        if (verb(m) == null || under(fullPath(resource, m), TOKEN_PATH)) continue;
        if (AccessTable.WEBHOOK.equals(verb(m) + " " + fullPath(resource, m))) continue;
        Requires requires = m.getAnnotation(Requires.class);
        levels.put(verb(m) + " " + fullPath(resource, m), requires == null ? null : requires.value());
      }
    return levels;
  }

  @Test
  void eachDeclaredLevelIsTheOneInAdr0022sTableAndEveryOperationHasARow() throws IOException {
    assertEquals(new TreeMap<>(AccessTable.LEVELS), declaredLevels());
  }

  /**
   * The table without the staff and invitation operations that PI5 added to the 41 before it, and
   * without the audit log, the delivery calendar, the reports, the imports, the units, the
   * variants, the stock, the recipes and the branches that came after.
   */
  private static Map<String, Access> beforePi5() {
    Map<String, Access> before = new TreeMap<>(AccessTable.LEVELS);
    before.keySet().removeIf(operation -> operation.matches("[A-Z]+ (staff|invitations)(/.*)?"));
    // And the audit log, which PI6 added after them.
    before.keySet().removeIf(operation -> operation.matches("[A-Z]+ audit-log(/.*)?"));
    // And the delivery calendar, which PI7 added after that.
    before
        .keySet()
        .removeIf(
            operation ->
                operation.matches(
                    "[A-Z]+ (settings/delivery-calendar(/.*)?|resellers/\\{id}/delivery-days)"));
    // And the reports, which PI8 added after that.
    before
        .keySet()
        .removeIf(
            operation -> operation.matches("[A-Z]+ (exports(/.*)?|resellers/\\{id}/statement)"));
    // And the imports, which PI8 added with them.
    before.keySet().removeIf(operation -> operation.matches("[A-Z]+ imports(/.*)?"));
    // And the units, which PI9 added after that.
    before
        .keySet()
        .removeIf(
            operation -> operation.matches("[A-Z]+ (units(/.*)?|products/\\{id}/selling-units(/.*)?)"));
    // And the variants, which PI10 added after that.
    before
        .keySet()
        .removeIf(operation -> operation.matches("[A-Z]+ products/\\{id}/variants(/.*)?"));
    // And the stock, which PI11 added after that.
    before
        .keySet()
        .removeIf(
            operation ->
                operation.matches("[A-Z]+ (stock(/.*)?|products/\\{id}/stock(-tracking)?(/.*)?)"));
    // And the lots, which PI12 added after that.
    before
        .keySet()
        .removeIf(
            operation ->
                operation.matches(
                    "[A-Z]+ (lots(/.*)?|products/\\{id}/lot-tracking(/.*)?|orders/\\{id}/lots)"));
    // And the products not for sale and the runs that were made, which PI13 added after that.
    before
        .keySet()
        .removeIf(
            operation ->
                operation.matches("[A-Z]+ (products/not-for-sale|production-runs(/.*)?)"));
    // And the suppliers, the purchase orders and what came of them, which PI14 added after that.
    before
        .keySet()
        .removeIf(
            operation -> operation.matches("[A-Z]+ (suppliers|purchase-orders|receiving)(/.*)?"));
    // And the branches, which PI15 added after that.
    before
        .keySet()
        .removeIf(
            operation -> operation.matches("[A-Z]+ (branches(/.*)?|resellers/\\{id}/branch)"));
    // And the payments, which PI16 added after that.
    before
        .keySet()
        .removeIf(
            operation ->
                operation.matches(
                    "[A-Z]+ (payments(/.*)?|resellers/\\{id}/(payments|receivable)|orders/\\{id}/credit)"));
    // And the online payments, which PI17 added after that.
    before
        .keySet()
        .removeIf(
            operation ->
                operation.matches(
                    "[A-Z]+ (settings/online-payments|orders/\\{id}/online-payment/check)"));
    // And the notifications, which PI19 added after that.
    before
        .keySet()
        .removeIf(
            operation ->
                operation.matches(
                    "[A-Z]+ (notifications(/.*)?|settings/sms|sms-messages|resellers/\\{id}/sms/(start|stop))"));
    // The tier price of a product as a whole was among them, until PI10 removed it.
    before.put("PUT products/{id}/tier-prices/{tierId}", Access.OWNER);
    before.put("DELETE products/{id}/tier-prices/{tierId}", Access.OWNER);
    return before;
  }

  private static long count(Map<String, Access> levels, Access level) {
    return levels.values().stream().filter(l -> l == level).count();
  }

  @Test
  void ofTheOperationsBeforePi5ThreeAreSignedInTwentyFiveMemberAndThirteenOwnerOnly() {
    var before = beforePi5();
    assertEquals(41, before.size());
    assertEquals(3, count(before, Access.SIGNED_IN));
    assertEquals(25, count(before, Access.MEMBER));
    assertEquals(13, count(before, Access.OWNER));
  }

  /** Where each owner area lives. The most specific prefix wins, so list those first. */
  private static final Map<String, String> AREAS = areas();

  private static Map<String, String> areas() {
    Map<String, String> areas = new LinkedHashMap<>();
    areas.put(
        "products/{id}/selling-units/{sellingUnitId}/tier-prices", "OwnerPriceTierResource");
    areas.put("products/{id}/selling-units", "OwnerSellingUnitResource");
    areas.put("products/{id}/variants/{variantId}/recipe", "OwnerRecipeResource");
    areas.put("products/{id}/variants", "OwnerVariantResource");
    areas.put("products/{id}/stock-tracking", "OwnerStockResource");
    areas.put("products/{id}/stock", "OwnerStockResource");
    areas.put("products/{id}/lot-tracking", "OwnerLotResource");
    areas.put("stock/{variantId}/lots", "OwnerLotResource");
    areas.put("stock/{variantId}/sorts", "OwnerLotResource");
    areas.put("stock/transfers", "OwnerTransferResource");
    areas.put("stock", "OwnerStockResource");
    areas.put("lots/expiring", "OwnerLotTraceResource");
    areas.put("orders/{id}/lots", "OwnerLotTraceResource");
    areas.put("lots/{lotId}/movements", "OwnerLotTraceResource");
    areas.put("lots", "OwnerLotResource");
    areas.put("resellers/{id}/price-tier", "OwnerPriceTierResource");
    areas.put("resellers/{id}/delivery-days", "OwnerDeliveryCalendarResource");
    areas.put("resellers/{id}/statement", "OwnerReportResource");
    areas.put("resellers/{id}/payments", "OwnerPaymentResource");
    areas.put("resellers/{id}/receivable", "OwnerPaymentResource");
    areas.put("orders/{id}/credit", "OwnerPaymentResource");
    areas.put("orders/{id}/online-payment", "OwnerOnlinePaymentResource");
    areas.put("resellers/{id}/sms", "OwnerSmsResource");
    areas.put("resellers/{id}/branch", "OwnerBranchResource");
    areas.put("branches", "OwnerBranchResource");
    areas.put("payments", "OwnerPaymentResource");
    areas.put("price-tiers", "OwnerPriceTierResource");
    areas.put("products/not-for-sale", "OwnerCatalogResource");
    areas.put("products", "OwnerCatalogResource");
    areas.put("production-runs", "OwnerProductionResource");
    areas.put("production-run", "OwnerProductionResource");
    areas.put("quotes", "OwnerQuoteResource");
    areas.put("settings/order-window", "OwnerOrderWindowResource");
    areas.put("settings/delivery-calendar", "OwnerDeliveryCalendarResource");
    areas.put("settings/online-payments", "OwnerOnlinePaymentResource");
    areas.put("settings/sms", "OwnerSmsResource");
    areas.put("sms-messages", "OwnerSmsResource");
    areas.put("settings", "OwnerResource");
    areas.put("staff", "OwnerStaffResource");
    areas.put("invitations", "InvitationResource");
    areas.put("audit-log", "OwnerAuditResource");
    areas.put("exports", "OwnerReportResource");
    areas.put("imports", "OwnerImportResource");
    areas.put("units", "OwnerUnitResource");
    areas.put("suppliers", "OwnerSupplierResource");
    areas.put("purchase-orders", "OwnerPurchaseOrderResource");
    areas.put("receiving", "OwnerReceivingResource");
    areas.put("notifications", "OwnerNotificationResource");
    areas.put("webhooks", "PaymentWebhookResource");
    areas.put("me", "AccountResource");
    areas.put("tenants", "AccountResource");
    return areas;
  }

  @Test
  void noOtherResourceDeclaresAPathInAnotherResourcesArea() throws IOException {
    List<String> strays = new ArrayList<>();
    for (Class<?> resource : resources()) {
      for (Method m : resource.getDeclaredMethods()) {
        if (verb(m) == null) continue;
        String path = fullPath(resource, m);
        for (var area : AREAS.entrySet()) {
          if (!under(path, area.getKey())) continue;
          if (!resource.getSimpleName().equals(area.getValue()))
            strays.add(resource.getSimpleName() + " " + verb(m) + " " + path);
          break;
        }
      }
    }
    assertEquals(List.of(), strays);
  }

  @Test
  void whoTheCallerIsLivesOnlyInTheAccountResource() {
    assertEquals(Set.of("GET me", "POST tenants"), operations("AccountResource"));
    Class<?> resource = load(API + "AccountResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  @Test
  void theOwnerResourceDeclaresOnlyTheSettingsOperations() {
    assertEquals(
        Set.of("GET settings", "PUT settings", "GET settings/preview"),
        operations("OwnerResource"));
  }

  @Test
  void staffAndTheirInvitationsAreOnlyInTheOwnerStaffResource() {
    assertEquals(
        Set.of(
            "GET staff",
            "POST staff/invitations",
            "DELETE staff/invitations/{id}",
            "DELETE staff/{id}"),
        operations("OwnerStaffResource"));
    Class<?> resource = load(API + "OwnerStaffResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  @Test
  void theAuditLogIsOnlyReadAndOnlyByTheOwnerInItsOwnAuthenticatedResource() throws Exception {
    assertEquals(Set.of("GET audit-log"), operations("OwnerAuditResource"));
    Class<?> resource = load(API + "OwnerAuditResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
    for (Method m : resource.getDeclaredMethods())
      if (verb(m) != null) assertEquals(Access.OWNER, m.getAnnotation(Requires.class).value());
  }

  @Test
  void theDeliveryCalendarIsOnlyInItsOwnAuthenticatedResourceAndOnlyForTheOwner() {
    assertEquals(
        Set.of(
            "GET settings/delivery-calendar",
            "PUT settings/delivery-calendar/cutoffs",
            "PUT settings/delivery-calendar/blackouts/{date}",
            "DELETE settings/delivery-calendar/blackouts/{date}",
            "PUT resellers/{id}/delivery-days"),
        operations("OwnerDeliveryCalendarResource"));
    Class<?> resource = load(API + "OwnerDeliveryCalendarResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
    for (Method m : resource.getDeclaredMethods())
      if (verb(m) != null) assertEquals(Access.OWNER, m.getAnnotation(Requires.class).value());
  }

  @Test
  void theReportsAreOnlyReadAndOnlyByTheOwnerInTheirOwnAuthenticatedResource() {
    assertEquals(
        Set.of(
            "GET exports/orders",
            "GET exports/sales-by-reseller",
            "GET exports/sales-by-product",
            "GET exports/sales-by-date",
            "GET resellers/{id}/statement"),
        operations("OwnerReportResource"));
    Class<?> resource = load(API + "OwnerReportResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
    for (Method m : resource.getDeclaredMethods())
      if (verb(m) != null) assertEquals(Access.OWNER, m.getAnnotation(Requires.class).value());
  }

  @Test
  void theImportsAreOnlyInTheirOwnAuthenticatedResourceAndOnlyForTheOwner() {
    assertEquals(
        Set.of("POST imports/products", "POST imports/resellers"),
        operations("OwnerImportResource"));
    Class<?> resource = load(API + "OwnerImportResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
    for (Method m : resource.getDeclaredMethods())
      if (verb(m) != null) assertEquals(Access.OWNER, m.getAnnotation(Requires.class).value());
  }

  @Test
  void theUnitsAreOnlyInTheirOwnAuthenticatedResourceAndOnlyForTheOwner() {
    assertEquals(Set.of("GET units", "POST units", "PUT units/{id}"), operations("OwnerUnitResource"));
    Class<?> resource = load(API + "OwnerUnitResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
    for (Method m : resource.getDeclaredMethods())
      if (verb(m) != null) assertEquals(Access.OWNER, m.getAnnotation(Requires.class).value());
  }

  @Test
  void theSellingUnitsAreOnlyInTheirOwnAuthenticatedResourceAndOnlyForTheOwner() {
    assertEquals(
        Set.of(
            "POST products/{id}/selling-units",
            "PUT products/{id}/selling-units/{sellingUnitId}"),
        operations("OwnerSellingUnitResource"));
    Class<?> resource = load(API + "OwnerSellingUnitResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
    for (Method m : resource.getDeclaredMethods())
      if (verb(m) != null) assertEquals(Access.OWNER, m.getAnnotation(Requires.class).value());
  }

  @Test
  void theVariantsAreOnlyInTheirOwnAuthenticatedResourceAndOnlyForTheOwner() {
    assertEquals(
        Set.of("POST products/{id}/variants", "PUT products/{id}/variants/{variantId}"),
        operations("OwnerVariantResource"));
    Class<?> resource = load(API + "OwnerVariantResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
    for (Method m : resource.getDeclaredMethods())
      if (verb(m) != null) assertEquals(Access.OWNER, m.getAnnotation(Requires.class).value());
  }

  @Test
  void theStockIsOnlyInItsOwnAuthenticatedResource() {
    assertEquals(
        Set.of(
            "GET stock",
            "GET stock/{variantId}/open-orders",
            "GET stock/{variantId}/movements",
            "POST stock/{variantId}/adjustments",
            "POST stock/{variantId}/counts",
            "PUT stock/{variantId}/reorder-point",
            "GET products/{id}/stock",
            "POST products/{id}/stock-tracking/start",
            "POST products/{id}/stock-tracking/stop"),
        operations("OwnerStockResource"));
    Class<?> resource = load(API + "OwnerStockResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  /** Plan PI12, X1. */
  @Test
  void theLotsAreOnlyInTheirOwnAuthenticatedResource() {
    assertEquals(
        Set.of(
            "POST products/{id}/lot-tracking/start",
            "POST products/{id}/lot-tracking/stop",
            "GET stock/{variantId}/lots",
            "POST stock/{variantId}/lots",
            "POST stock/{variantId}/sorts",
            "GET lots/{lotId}",
            "PUT lots/{lotId}",
            "POST lots/{lotId}/removals",
            "POST lots/{lotId}/counts"),
        operations("OwnerLotResource"));
    Class<?> resource = load(API + "OwnerLotResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  /** Plan PI12, X1: what is only read of the lots, across variants and orders. */
  @Test
  void whatIsReadAcrossTheLotsIsOnlyInTheirTraceResource() {
    assertEquals(
        Set.of("GET lots/expiring", "GET lots/{lotId}/movements", "GET orders/{id}/lots"),
        operations("OwnerLotTraceResource"));
    Class<?> resource = load(API + "OwnerLotTraceResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  /** Plan PI13, A7. */
  @Test
  void recipesAreOnlyInTheRecipeResource() {
    assertEquals(
        Set.of(
            "GET products/{id}/variants/{variantId}/recipe",
            "PUT products/{id}/variants/{variantId}/recipe",
            "DELETE products/{id}/variants/{variantId}/recipe"),
        operations("OwnerRecipeResource"));
    Class<?> resource = load(API + "OwnerRecipeResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  /** Plan PI14, X1. */
  @Test
  void theSuppliersAreOnlyInTheirOwnAuthenticatedResourceAndOnlyForTheOwner() {
    onlyTheOwners(
        "OwnerSupplierResource",
        "GET suppliers",
        "POST suppliers",
        "PUT suppliers/{id}",
        "GET suppliers/{id}/last-lines");
  }

  /** Plan PI14, X1. */
  @Test
  void thePurchaseOrdersAreOnlyInTheirOwnAuthenticatedResourceAndOnlyForTheOwner() {
    onlyTheOwners(
        "OwnerPurchaseOrderResource",
        "GET purchase-orders",
        "POST purchase-orders",
        "GET purchase-orders/{id}",
        "PUT purchase-orders/{id}",
        "POST purchase-orders/{id}/order",
        "POST purchase-orders/{id}/close",
        "POST purchase-orders/{id}/cancel");
  }

  /** Plan PI14, X2. */
  @Test
  void whatIsToComeIsOnlyInTheReceivingResourceAndForEveryMember() {
    only(
        Access.MEMBER,
        "OwnerReceivingResource",
        "GET receiving",
        "GET receiving/{purchaseOrderId}",
        "POST receiving/{purchaseOrderId}/receipts");
  }

  /** Plan PI15: each says its own level, which {@link AccessTable} pins. */
  @Test
  void theBranchesAreOnlyInTheirOwnAuthenticatedResource() {
    assertEquals(
        Set.of(
            "GET branches",
            "POST branches",
            "PUT branches/{id}",
            "POST branches/{id}/close",
            "PUT resellers/{id}/branch"),
        operations("OwnerBranchResource"));
    Class<?> resource = load(API + "OwnerBranchResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  /** Plan PI15, C-Z1. */
  @Test
  void theTransfersAreOnlyInTheirOwnResourceAndForEveryMember() {
    only(
        Access.MEMBER, "OwnerTransferResource", "POST stock/transfers", "GET stock/transfers");
  }

  /** Plan PI16, A-Z1, A-X2 and C-I1. */
  @Test
  void thePaymentsAreOnlyInTheirOwnResourceAndOnlyAVoidIsForTheOwnerAlone() {
    assertEquals(
        Set.of(
            "POST resellers/{id}/payments",
            "GET resellers/{id}/payments",
            "GET resellers/{id}/receivable",
            "POST payments/{id}/void",
            "POST orders/{id}/credit"),
        operations("OwnerPaymentResource"));
    Class<?> resource = load(API + "OwnerPaymentResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  /** Plan PI17, A-Z1 and B-Z1: {@link AccessTable} has the level of each. */
  @Test
  void thePayMongoAccountAndWhatIsAskedOfItAreOnlyInTheirOwnAuthenticatedResource() {
    assertEquals(
        Set.of(
            "GET settings/online-payments",
            "PUT settings/online-payments",
            "DELETE settings/online-payments",
            "POST orders/{id}/online-payment/check"),
        operations("OwnerOnlinePaymentResource"));
    Class<?> resource = load(API + "OwnerOnlinePaymentResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  /** Plan PI19, 3.3 and A-Z1. */
  @Test
  void theNotificationsAreOnlyInTheirOwnResourceAndForEveryMember() {
    only(
        Access.MEMBER,
        "OwnerNotificationResource",
        "GET notifications",
        "GET notifications/count",
        "POST notifications/read",
        "GET notifications/settings",
        "PUT notifications/settings");
  }

  /** Plan PI19, 3.7. */
  @Test
  void soManyOperationsAreForEveryMemberAndSoManyForTheOwner() {
    assertEquals(61, count(AccessTable.LEVELS, Access.MEMBER));
    assertEquals(70, count(AccessTable.LEVELS, Access.OWNER));
  }

  /** Plan PI19, 3.5: {@link AccessTable} has the level of each. */
  @Test
  void theTextsAreOnlyInTheirOwnAuthenticatedResource() {
    assertEquals(
        Set.of(
            "GET settings/sms",
            "PUT settings/sms",
            "DELETE settings/sms",
            "GET sms-messages",
            "POST resellers/{id}/sms/start",
            "POST resellers/{id}/sms/stop"),
        operations("OwnerSmsResource"));
    Class<?> resource = load(API + "OwnerSmsResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  /** Plan PI17, 3.6. */
  @Test
  void whatALinkPaysOnlineIsOnlyInItsOwnResource() {
    assertEquals(Set.of("GET ", "POST ", "POST check"), operations("ResellerPaymentResource"));
  }

  /** The class is authenticated and has exactly these operations, each for the owner alone. */
  private static void onlyTheOwners(String name, String... expected) {
    only(Access.OWNER, name, expected);
  }

  /** The same with each at this level. */
  private static void only(Access level, String name, String... expected) {
    assertEquals(Set.of(expected), operations(name));
    Class<?> resource = load(API + name);
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
    for (Method m : resource.getDeclaredMethods())
      if (verb(m) != null) assertEquals(level, m.getAnnotation(Requires.class).value());
  }

  @Test
  void theInvitedPersonsInvitationsAreOnlyInTheInvitationResource() {
    assertEquals(
        Set.of("GET invitations", "POST invitations/{id}/accept"), operations("InvitationResource"));
    Class<?> resource = load(API + "InvitationResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  @Test
  void accountsAnswersWhoTheCallerIsAndOwnersHasNoPartOfIt() {
    Class<?> accounts = load(PERSISTENCE + "Accounts");
    assertTrue(accounts != null, "Accounts does not exist");
    assertEquals(
        List.of("create", "me"),
        publicMethods(accounts).stream().map(Method::getName).sorted().toList());
    List<String> inOwners =
        publicMethods(load(PERSISTENCE + "Owners")).stream()
            .map(Method::getName)
            .filter(n -> n.equals("me") || n.equals("create") || n.equals("user"))
            .sorted()
            .toList();
    assertEquals(List.of(), inOwners);
  }

  @Test
  void productsAreOnlyInTheCatalogResource() {
    assertEquals(
        Set.of(
            "GET products",
            "POST products",
            "POST products/not-for-sale",
            "PUT products/{id}"),
        operations("OwnerCatalogResource"));
  }

  /** Plan PI13, A7 and B5. */
  @Test
  void whatThereIsToMakeAndWhatWasMadeAreOnlyInTheProductionResource() {
    assertEquals(
        Set.of(
            "GET production-run",
            "POST production-runs",
            "GET production-runs",
            "GET production-runs/{id}"),
        operations("OwnerProductionResource"));
    Class<?> resource = load(API + "OwnerProductionResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  @Test
  void priceTiersTierPricesAndTheResellersTierAreOnlyInThePriceTierResource() {
    assertEquals(
        Set.of(
            "GET price-tiers",
            "POST price-tiers",
            "PUT price-tiers/{id}",
            "GET price-tiers/{id}/prices",
            "PUT products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}",
            "DELETE products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}",
            "PUT resellers/{id}/price-tier"),
        operations("OwnerPriceTierResource"));
  }

  @Test
  void quotesAreOnlyInTheQuoteResource() {
    assertEquals(
        Set.of(
            "GET quotes",
            "POST quotes",
            "GET quotes/counts",
            "GET quotes/{id}",
            "POST quotes/{id}/send",
            "POST quotes/{id}/cancel"),
        operations("OwnerQuoteResource"));
  }

  @Test
  void theOrderListIsInOrderListsAndOrdersHasNoListOfItsOwn() {
    assertTrue(load(PERSISTENCE + "OrderLists") != null, "OrderLists does not exist");
    List<String> lists =
        publicMethods(load(PERSISTENCE + "Orders")).stream()
            .map(Method::getName)
            .filter(n -> n.equals("list"))
            .toList();
    assertEquals(List.of(), lists);
  }

  @Test
  void oneScheduleDatesEveryOrderAndOrdersHasNoDeliveryMethodOfItsOwn() {
    assertTrue(load(PERSISTENCE + "DeliverySchedule") != null, "DeliverySchedule does not exist");
    List<String> delivery =
        Arrays.stream(load(PERSISTENCE + "Orders").getDeclaredMethods())
            .map(Method::getName)
            .filter(n -> n.equals("delivery"))
            .toList();
    assertEquals(List.of(), delivery);
  }

  @Test
  void theQuoteListIsInQuoteListsAndQuotesHasNoListOfItsOwn() {
    assertTrue(load(PERSISTENCE + "QuoteLists") != null, "QuoteLists does not exist");
    List<String> lists =
        publicMethods(load(PERSISTENCE + "Quotes")).stream()
            .map(Method::getName)
            .filter(n -> n.equals("list"))
            .toList();
    assertEquals(List.of(), lists);
  }

  @Test
  void theQuoteCountsAreDeclaredOnlyByTheQuoteResource() throws IOException {
    List<String> declaring = new ArrayList<>();
    for (Class<?> resource : resources())
      for (Method m : resource.getDeclaredMethods())
        if ("GET".equals(verb(m)) && fullPath(resource, m).equals("quotes/counts"))
          declaring.add(resource.getSimpleName());
    assertEquals(List.of("OwnerQuoteResource"), declaring);
  }

  @Test
  void theOrderCountsAreDeclaredOnlyByTheOrderResource() throws IOException {
    List<String> declaring = new ArrayList<>();
    for (Class<?> resource : resources())
      for (Method m : resource.getDeclaredMethods())
        if ("GET".equals(verb(m)) && fullPath(resource, m).equals("orders/counts"))
          declaring.add(resource.getSimpleName());
    assertEquals(List.of("OwnerOrderResource"), declaring);
  }

  @Test
  void theOrderWindowIsOnlyInItsOwnAuthenticatedResource() {
    assertEquals(Set.of("PUT settings/order-window"), operations("OwnerOrderWindowResource"));
    Class<?> resource = load(API + "OwnerOrderWindowResource");
    assertTrue(resource != null && resource.isAnnotationPresent(Authenticated.class));
  }

  @Test
  void theOwnersServiceHasNoProductOrPriceTierMethod() {
    List<String> names =
        publicMethods(load(PERSISTENCE + "Owners")).stream()
            .map(Method::getName)
            .filter(n -> n.toLowerCase().contains("product") || n.toLowerCase().contains("tier"))
            .sorted()
            .toList();
    assertEquals(List.of(), names);
  }

  @Test
  void servicesHaveNoNullableIdParameterStandingForCreate() {
    List<String> offenders = new ArrayList<>();
    for (String name : new String[] {"Owners", "Accounts", "Catalog", "PriceTiers"}) {
      Class<?> service = load(PERSISTENCE + name);
      assertTrue(service != null, name + " does not exist");
      for (Method m : publicMethods(service))
        if (Arrays.asList(m.getParameterTypes()).contains(Long.class))
          offenders.add(name + "." + m.getName());
    }
    assertEquals(List.of(), offenders);
  }

  @Test
  void businessSettingsSavesTheSettingsAndOwnersOnlyReadsThem() {
    Class<?> settings = load(PERSISTENCE + "BusinessSettings");
    assertTrue(settings != null, "BusinessSettings does not exist");
    assertEquals(
        List.of("save"), publicMethods(settings).stream().map(Method::getName).sorted().toList());
    assertEquals(
        List.of("settings"),
        publicMethods(load(PERSISTENCE + "Owners")).stream().map(Method::getName).sorted().toList());
  }

  @Test
  void theOwnersServiceDoesNotReadSettingsThroughTheSaveOverload() {
    List<String> overloads =
        publicMethods(load(PERSISTENCE + "Owners")).stream()
            .filter(m -> m.getName().equals("settings"))
            .filter(m -> List.of(m.getParameterTypes()).contains(Requests.Settings.class))
            .map(Method::toGenericString)
            .toList();
    assertEquals(List.of(), overloads);
  }

  @Test
  void theAccountsServiceHasNoOneArgumentMe() {
    List<String> overloads =
        publicMethods(load(PERSISTENCE + "Accounts")).stream()
            .filter(m -> m.getName().equals("me") && m.getParameterCount() == 1)
            .map(Method::toGenericString)
            .toList();
    assertEquals(List.of(), overloads);
  }
}
