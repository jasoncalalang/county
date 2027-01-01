package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.junit.QuarkusTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Audit;

@QuarkusTest
class OpenApiContractTest {
  @Test
  void nullableResponseFieldsAreExplicitInTheContract() {
    var contract =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    for (String field :
        new String[] {
          "UserView.displayName",
          "UserView.email",
          "MeView.tenant",
          "ResellerView.lastOrderAt",
          "OrderView.confirmedAt",
          "OrderView.deliveredAt",
          "OrderView.cancelledAt",
          "OrderView.paidAt",
          "ProductView.price"
        }) {
      String[] pieces = field.split("\\.");
      Map<String, Object> schema =
          contract.getMap("components.schemas." + pieces[0] + ".properties." + pieces[1]);
      assertTrue(allowsNull(schema), "Missing nullability: " + field + " " + schema);
    }
  }

  @SuppressWarnings("unchecked")
  private boolean allowsNull(Map<String, Object> schema) {
    if (schema == null) return false;
    Object type = schema.get("type");
    if (Boolean.TRUE.equals(schema.get("nullable"))
        || "null".equals(type)
        || (type instanceof java.util.List<?> types && types.contains("null"))) return true;
    for (String composition : new String[] {"anyOf", "oneOf"}) {
      if (schema.get(composition) instanceof java.util.List<?> alternatives)
        for (Object alternative : alternatives)
          if (alternative instanceof Map<?, ?> map && allowsNull((Map<String, Object>) map))
            return true;
    }
    return false;
  }

  @Test
  void theOrderWindowInputTakesHoursAndMinutesAndNotATimeWithSeconds() {
    var contract =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    for (String field : new String[] {"start", "end"}) {
      Map<String, Object> schema =
          contract.getMap("components.schemas.OrderWindow.properties." + field);
      assertAll(
          field,
          () ->
              assertEquals(
                  "^([01]\\d|2[0-3]):[0-5]\\d$", schema.get("pattern"), "the HH:mm pattern"),
          () -> assertFalse(schema.containsKey("format"), "format: time means hh:mm:ss"),
          () -> assertTrue(allowsNull(schema), "an unset time stays null"));
    }
  }

  @Test
  void successResponsesExposeTypedSchemasIncludingCreationAndReplay() {
    var contract =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    Map<String, Object> schemas = contract.getMap("components.schemas");
    for (String name :
        new String[] {
          "BusinessView",
          "ProductView",
          "ResellerView",
          "OrderView",
          "OrderLineView",
          "CatalogView",
          "ProductionRunView",
          "MeView",
          "PriceTierView",
          "TierPricesView",
          "TierProductPriceView"
        }) assertNotNull(schemas.get(name), "Missing typed schema: " + name);
    Map<String, Object> orderProperties =
        contract.getMap("components.schemas.OrderView.properties");
    assertFalse(orderProperties.containsKey("tenantId"));
    assertFalse(orderProperties.containsKey("idempotencyKey"));
    assertEquals(
        "#/components/schemas/OrderLineView",
        contract.getString("components.schemas.OrderView.properties.lines.items.'$ref'"));
    for (String path :
        new String[] {
          "/api/settings",
          "/api/products",
          "/api/resellers",
          "/api/orders",
          "/api/orders/{id}",
          "/api/order/{token}",
          "/api/production-run",
          "/api/price-tiers",
          "/api/price-tiers/{id}/prices",
          "/api/units"
        }) {
      Map<String, Object> schema =
          contract.getMap(
              "paths.'" + path + "'.get.responses.'200'.content.'application/json'.schema");
      assertNotNull(schema, path);
      assertTrue(
          schema.containsKey("$ref") || schema.containsKey("items"), "Untyped response: " + path);
    }
    for (String status : new String[] {"200", "201"})
      assertEquals(
          "#/components/schemas/OrderView",
          contract.getString(
              "paths.'/api/order/{token}/orders'.post.responses.'"
                  + status
                  + "'.content.'application/json'.schema.'$ref'"));
    assertEquals(
        "#/components/schemas/ProductView",
        contract.getString(
            "paths.'/api/products'.post.responses.'201'.content.'application/json'.schema.'$ref'"));
    assertEquals(
        "#/components/schemas/PriceTierView",
        contract.getString(
            "paths.'/api/price-tiers'.post.responses.'201'.content.'application/json'.schema.'$ref'"));
    assertEquals(
        "#/components/schemas/UnitView",
        contract.getString(
            "paths.'/api/units/{id}'.put.responses.'200'.content.'application/json'.schema.'$ref'"));
    assertEquals(
        "#/components/schemas/UnitView",
        contract.getString(
            "paths.'/api/units'.post.responses.'201'.content.'application/json'.schema.'$ref'"));
  }

  /** Plan PI9: a unit is the business's own name, so no answer may promise one of the first three. */
  @Test
  void noViewSaysAUnitsNameIsOneOfAFixedList() {
    var contract =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    Map<String, Map<String, Object>> schemas = contract.getMap("components.schemas");
    java.util.List<String> limited =
        schemas.keySet().stream()
            .filter(name -> name.endsWith("View"))
            .filter(
                name ->
                    contract.get("components.schemas." + name + ".properties.unit.enum") != null)
            .sorted()
            .toList();
    assertEquals(java.util.List.of(), limited);
  }

  @Test
  void theDateOfALotIsADayOrNullWhereverItIsSent() {
    var contract =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    for (String body : java.util.List.of("LotReceipt", "LotSort", "LotCorrection", "ProductionRecord")) {
      Map<String, Object> schema =
          contract.getMap("components.schemas." + body + ".properties.expiresOn");
      assertNotNull(schema, body + " has no date");
      assertAll(
          body,
          () -> assertTrue(allowsNull(schema), "null is no date: " + schema),
          () -> assertEquals("date", schema.get("format"), "a day: " + schema),
          () -> assertFalse(schema.containsKey("$ref"), "a type that takes no null: " + schema));
    }
  }

  @Test
  void theSwitchOfAProductsLotsSaysItMayBeRefused() {
    var paths =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertAll(
        java.util.stream.Stream.of("start", "stop")
            .map(
                each ->
                    () -> {
                      Map<String, Object> responses =
                          paths.getMap(
                              "paths.'/api/products/{id}/lot-tracking/" + each + "'.post.responses");
                      assertTrue(responses.containsKey("409"), each + ": " + responses.keySet());
                      assertTrue(responses.containsKey("200"), each + ": " + responses.keySet());
                    }));
  }

  /** Plan PI17, 3.6 and 3.9: the order page shows the order again with the message of either. */
  @Test
  void payingAnOrderOnlineSaysItMayBeRefusedOrUnavailable() {
    Map<String, Object> responses =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getMap("paths.'/api/order/{token}/orders/{id}/online-payment'.post.responses");
    for (String status : new String[] {"200", "409", "503"})
      assertTrue(responses.containsKey(status), status + ": " + responses.keySet());
  }

  /** The operations that answer 204 with no body, as {@code "verb path"}. */
  private static final java.util.List<String> NO_CONTENT =
      java.util.List.of(
          "delete /api/staff/invitations/{id}",
          "delete /api/staff/{id}",
          "post /api/invitations/{id}/accept",
          "delete /api/settings/delivery-calendar/blackouts/{date}",
          "delete /api/products/{id}/variants/{variantId}/recipe");

  @Test
  @SuppressWarnings("unchecked")
  void anOperationThatAnswersNoContentSaysSoAndNotOK() {
    Map<String, Map<String, Map<String, Object>>> paths =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getMap("paths");
    for (String operation : NO_CONTENT) {
      String[] pieces = operation.split(" ");
      assertTrue(
          paths.containsKey(pieces[1]) && paths.get(pieces[1]).containsKey(pieces[0]),
          operation + " is not in the contract");
      var responses = (Map<String, Object>) paths.get(pieces[1]).get(pieces[0]).get("responses");
      assertTrue(responses.containsKey("204"), operation + " documents " + responses.keySet());
      assertFalse(responses.containsKey("200"), operation + " documents " + responses.keySet());
    }
  }

  @Test
  void theAuditLogsActionsAndFieldsInTheContractAreExactlyTheWireTextsOfItsEnums() {
    var contract =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertEquals(
        java.util.Arrays.stream(Audit.Action.values()).map(Audit.Action::wire).toList(),
        contract.getList("components.schemas.AuditEntryView.properties.action.enum", String.class));
    assertEquals(
        java.util.Arrays.stream(Audit.Field.values()).map(Audit.Field::wire).toList(),
        contract.getList("components.schemas.AuditChangeView.properties.field.enum", String.class));
  }

  /** Plan PI14, S8: a contact's mobile or email would stand in the address, and so in a log. */
  @Test
  void noOperationOfASupplierTakesAnythingInItsAddressButAnId() {
    Map<String, Map<String, Map<String, Object>>> paths =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getMap("paths");
    var ofSuppliers =
        paths.keySet().stream().filter(path -> path.startsWith("/api/suppliers")).toList();
    assertFalse(ofSuppliers.isEmpty());
    for (String path : ofSuppliers)
      for (var item : paths.get(path).entrySet()) {
        var parameters =
            item.getKey().equals("parameters")
                ? (Object) item.getValue()
                : item.getValue().getOrDefault("parameters", java.util.List.of());
        for (Object each : (java.util.List<?>) parameters) {
          var parameter = (Map<?, ?>) each;
          assertEquals("path", parameter.get("in"), path + " takes " + parameter.get("name"));
          assertEquals("id", parameter.get("name"), path);
        }
      }
  }

  /** Plan PI14, N1. */
  @Test
  void theSaveOfAProductSaysWhatKeepsItsUnit() {
    String description =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getString("paths.'/api/products/{id}'.put.description");
    assertNotNull(description);
    assertTrue(description.contains("purchase order"), description);
  }

  /** What the operations under a reseller's link are, and what they answer or take. */
  private record Link(java.util.Set<String> operations, java.util.Set<String> properties) {
    static Link read() {
      var contract =
          given()
              .basePath("")
              .accept("application/json")
              .get("/q/openapi")
              .then()
              .statusCode(200)
              .extract()
              .jsonPath();
      Map<String, Map<String, Object>> paths = contract.getMap("paths");
      Map<String, Object> schemas = contract.getMap("components.schemas");
      var operations = new java.util.TreeSet<String>();
      var reached = new java.util.TreeSet<String>();
      var properties = new java.util.TreeSet<String>();
      var waiting = new java.util.ArrayDeque<Object>();
      paths.forEach(
          (path, item) -> {
            if (!path.startsWith("/api/order/{token}")) return;
            item.keySet().stream()
                .filter(verb -> !verb.equals("parameters"))
                .map(verb -> verb + path.substring("/api/order/{token}".length()))
                .forEach(operations::add);
            waiting.add(item);
          });
      while (!waiting.isEmpty()) {
        Object node = waiting.remove();
        if (node instanceof java.util.List<?> list) waiting.addAll(list);
        if (!(node instanceof Map<?, ?> map)) continue;
        if (map.get("$ref") instanceof String ref) {
          String name = ref.substring(ref.lastIndexOf('/') + 1);
          if (reached.add(name)) waiting.add(schemas.get(name));
        }
        if (map.get("properties") instanceof Map<?, ?> fields)
          fields.keySet().forEach(field -> properties.add(field.toString()));
        waiting.addAll(map.values());
      }
      assertTrue(
          reached.containsAll(
              java.util.List.of("CatalogView", "OrderView", "OrderLineView", "QuoteView")),
          "The walk must reach what a link answers: " + reached);
      return new Link(operations, properties);
    }
  }

  /** Plan PI14, Z3: what the business pays, whom it buys from and what is to come are its own. */
  @Test
  void nothingAResellersLinkAnswersOrTakesNamesACostOrASupplier() {
    var properties = Link.read().properties();
    properties.removeIf(
        name -> !name.equals("cost") && !name.equals("onOrder") && !name.startsWith("supplier"));
    assertEquals(java.util.Set.of(), properties);
  }

  /**
   * Plan PI16, A-X1 (T12): a reseller is told of no payment, and records none. Plan PI17, 3.8: what
   * an order's link can pay online is beside the operations it had.
   */
  @Test
  void nothingAResellersLinkAnswersOrTakesIsOfAPaymentAndItHasTheOperationsItHad() {
    var link = Link.read();
    link.properties()
        .retainAll(
            java.util.Set.of(
                "amountPaid",
                "amountDue",
                "paymentStatus",
                "payments",
                "morePayments",
                "owed",
                "credit",
                "reference",
                "method"));
    assertEquals(java.util.Set.of(), link.properties());
    assertEquals(
        java.util.Set.of(
            "get",
            "post/orders",
            "get/orders/{id}",
            "post/orders/{id}/cancel",
            "get/orders/{id}/online-payment",
            "post/orders/{id}/online-payment",
            "post/orders/{id}/online-payment/check",
            "get/orders/{id}/discrepancy",
            "post/orders/{id}/discrepancy/approve",
            "post/orders/{id}/discrepancy/decline",
            "get/quotes",
            "post/orders/{id}/discrepancy",
            "get/quotes/{id}",
            "post/quotes/{id}/accept",
            "post/quotes/{id}/decline"),
        link.operations());
  }

  /** Plan PI17, B-X1 (T18): this is the whole of what a link is told of paying online. */
  @Test
  void whatALinkIsToldOfPayingOnlineHasTheseFieldsAndNoOther() {
    Map<String, Map<String, Map<String, Object>>> schemas =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getMap("components.schemas");
    assertEquals(
        java.util.Set.of("offered", "amount", "test", "waiting"),
        schemas.get("OnlineOfferView").get("properties").keySet());
    assertEquals(
        java.util.Set.of("checkoutUrl"),
        schemas.get("CheckoutView").get("properties").keySet());
  }

  /** Plan PI16, A-N1 (T15): what a payment says would stand in the address, and so in a log. */
  @Test
  void noOperationOfAPaymentTakesAnythingInItsAddressButAnIdAndThePageOfTheList() {
    Map<String, Map<String, Map<String, Object>>> paths =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getMap("paths");
    var taken = new java.util.TreeMap<String, java.util.Set<String>>();
    for (String operation : PaymentApi.operations()) {
      String[] pieces = operation.split(" ");
      var item = paths.get("/api/" + pieces[1]);
      assertTrue(item != null, "the contract has no " + operation);
      var parameters =
          (java.util.List<?>)
              item.get(pieces[0].toLowerCase(java.util.Locale.ROOT))
                  .getOrDefault("parameters", java.util.List.of());
      var names = new java.util.TreeSet<String>();
      for (Object each : parameters)
        names.add(((Map<?, ?>) each).get("in") + " " + ((Map<?, ?>) each).get("name"));
      assertFalse(item.containsKey("parameters"), pieces[1]);
      taken.put(operation, names);
    }
    assertEquals(
        Map.of(
            "GET resellers/{id}/payments",
            java.util.Set.of("path id", "query limit", "query after"),
            "GET resellers/{id}/receivable",
            java.util.Set.of("path id"),
            "POST resellers/{id}/payments",
            java.util.Set.of("path id"),
            "POST payments/{id}/void",
            java.util.Set.of("path id"),
            "POST orders/{id}/credit",
            java.util.Set.of("path id")),
        taken);
  }

  /** Plan PI17, A-X1, T9: a key goes in once and nothing of it, or of its endpoint, comes out. */
  @Test
  void theOnlySecretOfTheContractIsTheKeyAnOwnerSendsAndItIsWriteOnly() {
    var contract =
        given()
            .basePath("")
            .accept("application/json")
            .get("/q/openapi")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    Map<String, Map<String, Object>> schemas = contract.getMap("components.schemas");
    var secrets = new java.util.TreeSet<String>();
    for (var schema : schemas.entrySet())
      if (schema.getValue().get("properties") instanceof Map<?, ?> properties)
        for (Object name : properties.keySet())
          if (name.toString().matches("(?i).*(secret|seal|hook|password|credential).*"))
            secrets.add(schema.getKey() + "." + name);
    assertEquals(java.util.Set.of("PayMongoKey.secretKey"), secrets);
    Map<String, Object> key =
        contract.getMap("components.schemas.PayMongoKey.properties.secretKey");
    assertEquals(true, key.get("writeOnly"));
    assertEquals(
        java.util.Set.of("available", "state", "connectedAt"),
        contract.getMap("components.schemas.OnlinePaymentsView.properties").keySet());
  }
}
