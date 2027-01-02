package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.ContractOperations.Operation;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.persistence.NotificationMarks;
import ph.com.ridgewell.county.persistence.NotificationSettings;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/**
 * Who may call what, over the whole contract: every operation is tried as each kind of caller, and
 * the answer is the one ADR 0022's table gives.
 */
@QuarkusTest
class StaffAccessApiTest {
  @Inject AgroalDataSource source;
  @Inject NotificationMarks marks;
  @Inject NotificationSettings settings;

  /** The operation with an empty body, or with everything it needs to be a valid request. */
  private static Response call(Operation operation, boolean valid) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(valid ? AccessTable.validBody(operation.key()) : "{}")
        .request(
            operation.verb().toUpperCase(),
            operation.urlWith("1") + (valid ? AccessTable.validQuery(operation.key()) : ""));
  }

  private static List<Operation> operationsAbove(Access level) {
    return ContractOperations.ofPeople().stream()
        .filter(o -> AccessTable.LEVELS.get(o.key()) != null)
        .filter(o -> AccessTable.LEVELS.get(o.key()).compareTo(level) > 0)
        .toList();
  }

  @Test
  void theWalkReachesEveryRowOfTheTable() {
    assertEquals(
        new java.util.TreeSet<>(AccessTable.LEVELS.keySet()),
        new java.util.TreeSet<>(ContractOperations.ofPeople().stream().map(Operation::key).toList()));
  }

  @Test
  @TestSecurity(
      user = "access-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-nobody")})
  void aSignedInCallerWithNoBusinessIsNotFoundOnEveryMemberAndOwnerOperation() {
    List<String> wrong = new ArrayList<>();
    var operations = operationsAbove(Access.SIGNED_IN);
    assertEquals(
        AccessTable.at(Access.MEMBER).size() + AccessTable.at(Access.OWNER).size(),
        operations.size());
    for (Operation operation : operations)
      for (boolean valid : List.of(false, true)) {
        var response = call(operation, valid);
        String detail = response.statusCode() == 404 ? response.jsonPath().getString("detail") : "";
        if (response.statusCode() != 404 || !"Not found".equals(detail))
          wrong.add(
              operation.key() + (valid ? " valid" : " empty") + " -> " + response.statusCode());
      }
    assertEquals(List.of(), wrong);
  }

  @Test
  @TestSecurity(
      user = "access-nobody-signed-in",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-nobody-signed-in")})
  void theSignedInOperationsStillAnswerACallerWithNoBusiness() {
    given().basePath("").get("/api/me").then().statusCode(200).body("tenant", nullValue());
    given().basePath("").get("/api/invitations").then().statusCode(200).body("$", hasSize(0));
    given()
        .basePath("")
        .post("/api/invitations/1/accept")
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    given()
        .basePath("")
        .queryParam("cutoff", "16:00")
        .queryParam("deliveryDays", "1")
        .get("/api/settings/preview")
        .then()
        .statusCode(200);
    given()
        .basePath("")
        .contentType("application/json")
        .body(AccessTable.validBody("POST tenants"))
        .post("/api/tenants")
        .then()
        .statusCode(201);
  }

  @Test
  @TestSecurity(
      user = "access-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner")})
  void theOwnerIsRefusedNothingForItsLevelAndSeesItsBusiness() throws Exception {
    try (var c = source.getConnection()) {
      TestOwners.createBusiness(c, "access-owner");
    }
    given().basePath("").get("/api/settings").then().statusCode(200);
    given().basePath("").get("/api/orders").then().statusCode(200);
    List<String> refused = new ArrayList<>();
    for (Operation operation : ContractOperations.ofPeople())
      for (boolean valid : List.of(false, true)) {
        int status = call(operation, valid).statusCode();
        if (status == 403 || status == 401) refused.add(operation.key() + " -> " + status);
      }
    assertEquals(List.of(), refused);
  }

  /** One business with something of each kind an owner-only operation changes, and a staff member. */
  record World(
      long tenant,
      long product,
      long tier,
      long reseller,
      long unit,
      long variant,
      long sellingUnit,
      long lot,
      long order,
      long ingredient,
      long run,
      long supplier,
      long purchaseOrder,
      long branch) {
    /** The same business with another of its branches to act on. */
    World at(long other) {
      return new World(
          tenant,
          product,
          tier,
          reseller,
          unit,
          variant,
          sellingUnit,
          lot,
          order,
          ingredient,
          run,
          supplier,
          purchaseOrder,
          other);
    }
  }

  /** Ids no business has, where an operation that was let through would look one up. */
  private static final World NOWHERE =
      new World(
          0, Long.MAX_VALUE, 0, 0, 0, Long.MAX_VALUE, 0, Long.MAX_VALUE, 0, 0, 0, Long.MAX_VALUE,
          Long.MAX_VALUE, Long.MAX_VALUE);

  private World world(String ownerSubject, String staffSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, ownerSubject);
      TestOwners.addStaff(c, tenant, staffSubject);
      long product = CatalogFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long tier =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO price_tier(tenant_id,name) VALUES (?, 'Wholesale') RETURNING id",
                  tenant));
      CatalogFixtures.tierPrice(c, tenant, product, tier, "100");
      long variant = CatalogFixtures.firstVariant(c, product);
      TestSql.execute(c, "UPDATE product_variant SET label = '250 g' WHERE id = ?", variant);
      String token = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
      long reseller =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
                      + TestSql.firstBranch(tenant)
                      + ",'Rosa', '+639171234567', ?) RETURNING id",
                  tenant,
                  token));
      long ingredient = RecipeShop.notForSale(c, tenant, "Pork", "kg").variant();
      long supplier = PurchaseFixtures.supplier(c, tenant, "Acme");
      long order = deliveredOrder(c, tenant, reseller);
      // A mark goes no further than what happened: with nothing told, none would ever be stored.
      TestSql.execute(
          c, NotificationFixtures.NOTIFICATION, reseller, "order_placed", order, null, tenant);
      return new World(
          tenant,
          product,
          tier,
          reseller,
          UnitFixtures.unit(c, tenant, "crate", false),
          variant,
          SellingUnitFixtures.base(c, product),
          emptyLot(c, variant),
          order,
          ingredient,
          RecipeShop.run(c, variant, AuditRows.owner(c, tenant), "5"),
          supplier,
          PurchaseFixtures.order(c, tenant, supplier, ingredient, "draft"),
          BranchFixtures.first(c, tenant));
    }
  }

  /** An order with nothing on it, so what was sold of the product stays nothing. */
  private static long deliveredOrder(Connection c, long tenant, long reseller) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO sales_order(tenant_id,branch_id,reseller_id,number,placed_at,"
                + "delivery_date,status,total,idempotency_key) VALUES (?,"
                + TestSql.firstBranch(tenant)
                + ",?,1,now(),current_date,'delivered',0,?) RETURNING id",
            tenant,
            reseller,
            UUID.randomUUID()));
  }

  /** A lot nothing ever moved, so the product's unit may still change. */
  private static long emptyLot(Connection c, long variant) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO stock_lot(tenant_id,level_id,code,created_at) SELECT tenant_id, id, 'A1',"
                + " now() FROM stock_level WHERE variant_id = ? RETURNING id",
            variant));
  }

  private static String sellingUnitPath(World w) {
    return "/api/products/" + w.product + "/selling-units/" + w.sellingUnit;
  }

  /** Everything an owner-only operation could change, as JSON text, to compare before and after. */
  private String everythingOf(World w) throws SQLException {
    try (Connection c = source.getConnection()) {
      List<String> parts = new ArrayList<>();
      parts.add(json(c, "business", "id = ?", w.tenant));
      for (String table :
          List.of(
              "product",
              "price_tier",
              "product_tier_price",
              "reseller",
              "branch",
              "delivery_blackout",
              "cutoff_override",
              "import_batch",
              "unit",
              "product_variant",
              "selling_unit",
              "selling_unit_tier_price",
              "stock_level",
              "stock_lot",
              "stock_movement",
              "stock_transfer",
              "recipe",
              "recipe_line",
              "production_run",
              "production_run_line",
              "supplier",
              "purchase_order",
              "purchase_order_line",
              "purchase_receipt",
              "purchase_receipt_line",
              "payment",
              "payment_allocation",
              "payment_void",
              "payment_connection",
              "sms_connection",
              "sms_message",
              "notification",
              "notification_read",
              "notification_setting",
              "email_delivery"))
        parts.add(json(c, table, "tenant_id = ?", w.tenant));
      return String.join("\n", parts);
    }
  }

  /** The rows of a table, as text the database writes, so array and time columns compare by value. */
  private static String json(Connection c, String table, String where, long id)
      throws SQLException {
    return TestSql.rows(
            c,
            "SELECT coalesce(json_agg(t ORDER BY t::text)::text, '[]') AS rows FROM "
                + table
                + " t WHERE "
                + where,
            id)
        .getFirst()
        .get("rows")
        .toString();
  }

  private static void refusedAsOwnerOnly(Response response) {
    response
        .then()
        .statusCode(403)
        .contentType("application/problem+json")
        .body("detail", is("Only the owner can do this"))
        .body("title", is("Forbidden"))
        .body("errors.size()", is(0));
  }

  @Test
  @TestSecurity(
      user = "access-staff-walk",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-walk")})
  void staffAreRefusedExactlyOnTheOwnerOnlyOperationsOfTheContract() throws SQLException {
    world("access-staff-walk-owner", "access-staff-walk");
    var operations = ContractOperations.ofPeople();
    assertEquals(
        operations.size(),
        AccessTable.at(Access.SIGNED_IN).size()
            + AccessTable.at(Access.MEMBER).size()
            + AccessTable.at(Access.OWNER).size());
    List<String> wrong = new ArrayList<>();
    for (Operation operation : operations) {
      // R12 covers POST /tenants: a caller with no business creates one.
      if (operation.key().equals("POST tenants")) continue;
      boolean ownerOnly = AccessTable.at(Access.OWNER).contains(operation.key());
      for (boolean valid : List.of(false, true)) {
        var response = call(operation, valid);
        // The answer is read only then: a 204 has no body to read.
        boolean refused =
            response.statusCode() == 403
                && "Only the owner can do this".equals(response.jsonPath().getString("detail"));
        if (ownerOnly != refused)
          wrong.add(
              operation.key() + (valid ? " valid" : " empty") + " -> " + response.statusCode());
      }
    }
    assertEquals(List.of(), wrong);
  }

  @Test
  @TestSecurity(
      user = "access-staff-claims",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-claims")})
  void aRoleOrATenantNamedInTheRequestChangesNothingForStaff() throws SQLException {
    World w = world("access-staff-claims-owner", "access-staff-claims");
    String before = everythingOf(w);
    String settings = AccessTable.validBody("PUT settings");
    String withClaims =
        settings.substring(0, settings.length() - 1)
            + ",\"role\":\"owner\",\"tenantId\":"
            + w.tenant
            + "}";
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .queryParam("role", "owner")
            .queryParam("tenantId", w.tenant)
            .body(settings)
            .put("/api/settings"));
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .header("X-Role", "owner")
            .header("X-Tenant-Id", w.tenant)
            .body(settings)
            .put("/api/settings"));
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .body(withClaims)
            .put("/api/settings"));
    assertEquals(before, everythingOf(w));
  }

  @Test
  @TestSecurity(
      user = "access-staff-products",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-products")})
  void staffCannotAddOrChangeAProduct() throws SQLException {
    World w = world("access-staff-products-owner", "access-staff-products");
    String before = everythingOf(w);
    String change =
        "{\"name\":\"Renamed\",\"unitId\":"
            + w.unit
            + ",\"price\":999,\"active\":false,"
            + "\"minOrderQuantity\":5}";
    refusedAsOwnerOnly(
        given().basePath("").contentType("application/json").body(change).post("/api/products"));
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .body(change.replace(",\"price\":999", ""))
            .put("/api/products/" + w.product));
    assertEquals(before, everythingOf(w));
  }

  @Test
  @TestSecurity(
      user = "access-staff-tiers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-tiers")})
  void staffCannotReadOrChangePriceTiersTierPricesOrAResellersTier() throws SQLException {
    World w = world("access-staff-tiers-owner", "access-staff-tiers");
    String before = everythingOf(w);
    String tier = "{\"name\":\"Gold\",\"active\":false}";
    String json = "application/json";
    refusedAsOwnerOnly(given().basePath("").contentType(json).body(tier).post("/api/price-tiers"));
    refusedAsOwnerOnly(
        given().basePath("").contentType(json).body(tier).put("/api/price-tiers/" + w.tier));
    refusedAsOwnerOnly(given().basePath("").get("/api/price-tiers/" + w.tier + "/prices"));
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType(json)
            .body("{\"price\":1}")
            .put(sellingUnitPath(w) + "/tier-prices/" + w.tier));
    refusedAsOwnerOnly(
        given().basePath("").delete(sellingUnitPath(w) + "/tier-prices/" + w.tier));
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType(json)
            .body("{\"priceTierId\":" + w.tier + "}")
            .put("/api/resellers/" + w.reseller + "/price-tier"));
    assertEquals(before, everythingOf(w));
  }

  @Test
  @TestSecurity(
      user = "access-staff-resellers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-resellers")})
  void staffCannotEditBlockOrUnblockAReseller() throws SQLException {
    World w = world("access-staff-resellers-owner", "access-staff-resellers");
    String before = everythingOf(w);
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Renamed\",\"mobile\":\"+639170000000\"}")
            .put("/api/resellers/" + w.reseller));
    refusedAsOwnerOnly(given().basePath("").post("/api/resellers/" + w.reseller + "/block"));
    refusedAsOwnerOnly(given().basePath("").post("/api/resellers/" + w.reseller + "/unblock"));
    assertEquals(before, everythingOf(w));
  }

  @Test
  @TestSecurity(
      user = "access-staff-settings",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-settings")})
  void staffCannotSaveSettingsOrTheOrderWindow() throws SQLException {
    World w = world("access-staff-settings-owner", "access-staff-settings");
    String before = everythingOf(w);
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Renamed\",\"cutoff\":\"09:00\",\"deliveryDays\":[1]}")
            .put("/api/settings"));
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"start\":\"08:00\",\"end\":\"12:00\",\"restrictedDays\":[7]}")
            .put("/api/settings/order-window"));
    assertEquals(before, everythingOf(w));
  }

  @Test
  @TestSecurity(
      user = "access-owner-changes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-changes")})
  void theOwnerMakesTheChangesStaffAreRefused() throws SQLException {
    World w = world("access-owner-changes", "access-owner-changes-staff");
    String json = "application/json";
    given()
        .basePath("")
        .contentType(json)
        .body("{\"name\":\"Renamed\",\"unitId\":" + w.unit + ",\"active\":false}")
        .put("/api/products/" + w.product)
        .then()
        .statusCode(200)
        .body("name", equalTo("Renamed"));
    given()
        .basePath("")
        .contentType(json)
        .body("{\"name\":\"Gold\"}")
        .put("/api/price-tiers/" + w.tier)
        .then()
        .statusCode(200);
    given()
        .basePath("")
        .contentType(json)
        .body("{\"name\":\"Renamed\",\"mobile\":\"+639170000000\"}")
        .put("/api/resellers/" + w.reseller)
        .then()
        .statusCode(200);
    given()
        .basePath("")
        .contentType(json)
        .body("{\"name\":\"Renamed\",\"cutoff\":\"09:00\",\"deliveryDays\":[1]}")
        .put("/api/settings")
        .then()
        .statusCode(200);
  }

  /** A day the owner could close now: a week from today in Manila, by the system clock. */
  private static final String SAVABLE_DATE =
      java.time.LocalDate.now(java.time.ZoneId.of("Asia/Manila")).plusDays(7).toString();

  /** A day the world's owner has already closed, two weeks from today. */
  private static final String CLOSED_DATE =
      java.time.LocalDate.now(java.time.ZoneId.of("Asia/Manila")).plusDays(14).toString();

  private void closeDay(World w, String date) throws SQLException {
    try (Connection c = source.getConnection()) {
      CalendarFixtures.closeDay(c, w.tenant, date, "");
    }
  }

  private static Response resellerDays(long reseller) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"deliveryDays\":[2,5]}")
        .put("/api/resellers/" + reseller + "/delivery-days");
  }

  private static final String FRIDAY_NOON = "{\"cutoffs\":[{\"day\":5,\"cutoff\":\"12:00\"}]}";

  @Test
  @TestSecurity(
      user = "access-staff-calendar",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-calendar")})
  void staffAreRefusedTheDeliveryCalendarAndNothingIsWritten() throws SQLException {
    World w = world("access-staff-calendar-owner", "access-staff-calendar");
    closeDay(w, CLOSED_DATE);
    String before = everythingOf(w);
    refusedAsOwnerOnly(given().basePath("").get("/api/settings/delivery-calendar"));
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .body(FRIDAY_NOON)
            .put("/api/settings/delivery-calendar/cutoffs"));
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"label\":\"Staff day\"}")
            .put("/api/settings/delivery-calendar/blackouts/" + SAVABLE_DATE));
    refusedAsOwnerOnly(
        given().basePath("").delete("/api/settings/delivery-calendar/blackouts/" + CLOSED_DATE));
    refusedAsOwnerOnly(resellerDays(w.reseller));
    World other = world("access-staff-calendar-other", "access-staff-calendar-other-staff");
    String asOthers = resellerDays(other.reseller).asString();
    assertEquals(resellerDays(w.reseller).asString(), asOthers);
    assertEquals(before, everythingOf(w));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "access-owner-calendar",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-calendar")})
  void theOwnerReadsAndChangesTheDeliveryCalendarStaffAreRefused() throws SQLException {
    World w = world("access-owner-calendar", "access-owner-calendar-staff");
    closeDay(w, CLOSED_DATE);
    given().basePath("").get("/api/settings/delivery-calendar").then().statusCode(200);
    given()
        .basePath("")
        .contentType("application/json")
        .body(FRIDAY_NOON)
        .put("/api/settings/delivery-calendar/cutoffs")
        .then()
        .statusCode(200)
        .body("cutoffs[0].day", is(5));
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"label\":\"Owner day\"}")
        .put("/api/settings/delivery-calendar/blackouts/" + SAVABLE_DATE)
        .then()
        .statusCode(200)
        .body("blackouts.date", hasItem(SAVABLE_DATE));
    given()
        .basePath("")
        .delete("/api/settings/delivery-calendar/blackouts/" + CLOSED_DATE)
        .then()
        .statusCode(204);
    resellerDays(w.reseller).then().statusCode(200).body("deliveryDays", contains(2, 5));
  }

  @Test
  @TestSecurity(
      user = "access-removed-calendar",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-calendar")})
  void aRemovedStaffMemberIsNotFoundOnTheDeliveryCalendar() throws SQLException {
    World w = world("access-removed-calendar-owner", "access-removed-calendar");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    closeDay(w, CLOSED_DATE);
    String before = everythingOf(w);
    for (var response :
        List.of(
            given().basePath("").get("/api/settings/delivery-calendar"),
            given()
                .basePath("")
                .contentType("application/json")
                .body(FRIDAY_NOON)
                .put("/api/settings/delivery-calendar/cutoffs"),
            given()
                .basePath("")
                .contentType("application/json")
                .body("{}")
                .put("/api/settings/delivery-calendar/blackouts/" + SAVABLE_DATE),
            given().basePath("").delete("/api/settings/delivery-calendar/blackouts/" + CLOSED_DATE),
            resellerDays(w.reseller)))
      response.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  private long invitation(long tenant, String email) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.inviteForAWeek(c, tenant, email);
    }
  }

  /** Adds a staff member to the business and answers the id of their staff row. */
  private long staffMember(long tenant, String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long user = TestOwners.addStaff(c, tenant, subject);
      return TestSql.id(
          TestSql.one(
              c, "SELECT id FROM staff_member WHERE tenant_id = ? AND user_id = ?", tenant, user));
    }
  }

  private long staffRows(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ((Number)
              TestSql.one(c, "SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant)
                  .get("n"))
          .longValue();
    }
  }

  private long invitationRows(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.invitations(c, tenant);
    }
  }

  @Test
  @TestSecurity(
      user = "access-staff-staffops",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-staffops")})
  void staffAreRefusedTheStaffOperationsAndNothingIsWritten() throws SQLException {
    World w = world("access-staff-staffops-owner", "access-staff-staffops");
    long invitation = invitation(w.tenant, "kept.invitation@gmail.com");
    refusedAsOwnerOnly(given().basePath("").get("/api/staff"));
    refusedAsOwnerOnly(
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"email\":\"staff.invites@gmail.com\"}")
            .post("/api/staff/invitations"));
    refusedAsOwnerOnly(given().basePath("").delete("/api/staff/invitations/" + invitation));
    long colleague = staffMember(w.tenant, "access-staff-staffops-colleague");
    refusedAsOwnerOnly(given().basePath("").delete("/api/staff/" + colleague));
    assertEquals(1, invitationRows(w.tenant));
    assertEquals(2, staffRows(w.tenant));
  }

  @Test
  @TestSecurity(
      user = "access-owner-staffops",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-staffops")})
  void theOwnerMakesTheStaffCalls() throws SQLException {
    World w = world("access-owner-staffops", "access-owner-staffops-staff");
    long invitation = invitation(w.tenant, "cancelled.by.owner@gmail.com");
    given().basePath("").get("/api/staff").then().statusCode(200);
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"email\":\"owner.invites@gmail.com\"}")
        .post("/api/staff/invitations")
        .then()
        .statusCode(201);
    given().basePath("").delete("/api/staff/invitations/" + invitation).then().statusCode(204);
    long colleague = staffMember(w.tenant, "access-owner-staffops-colleague");
    given().basePath("").delete("/api/staff/" + colleague).then().statusCode(204);
    assertEquals(1, invitationRows(w.tenant));
    assertEquals(1, staffRows(w.tenant));
  }

  /** The operation's address with the world's own ids, so a call that got through would change them. */
  private static String urlIn(World w, Operation operation, long invitation, long colleague) {
    String path = operation.path();
    if (path.startsWith("/api/products/"))
      return path.replace("{id}", String.valueOf(w.product))
          .replace("{variantId}", String.valueOf(w.variant))
          .replace("{sellingUnitId}", String.valueOf(w.sellingUnit))
          .replace("{tierId}", String.valueOf(w.tier));
    if (path.startsWith("/api/stock/"))
      return path.replace("{variantId}", String.valueOf(w.variant));
    if (path.startsWith("/api/lots/")) return path.replace("{lotId}", String.valueOf(w.lot));
    if (path.startsWith("/api/price-tiers/")) return path.replace("{id}", String.valueOf(w.tier));
    if (path.startsWith("/api/units/")) return path.replace("{id}", String.valueOf(w.unit));
    if (path.startsWith("/api/branches/")) return path.replace("{id}", String.valueOf(w.branch));
    if (path.startsWith("/api/suppliers/"))
      return path.replace("{id}", String.valueOf(w.supplier));
    if (path.startsWith("/api/purchase-orders/"))
      return path.replace("{id}", String.valueOf(w.purchaseOrder));
    if (path.startsWith("/api/receiving/"))
      return path.replace("{purchaseOrderId}", String.valueOf(w.purchaseOrder));
    if (path.startsWith("/api/resellers/")) return path.replace("{id}", String.valueOf(w.reseller));
    if (path.startsWith("/api/staff/invitations/"))
      return path.replace("{id}", String.valueOf(invitation));
    if (path.startsWith("/api/staff/")) return path.replace("{id}", String.valueOf(colleague));
    if (path.contains("{date}")) return path.replace("{date}", SAVABLE_DATE);
    return operation.urlWith("1");
  }

  @Test
  @TestSecurity(
      user = "access-staff-audit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-audit")})
  void theStaffWalkOverTheOwnerOnlyOperationsWithValidBodiesLeavesNoAuditEntry()
      throws SQLException {
    World w = world("access-staff-audit-owner", "access-staff-audit");
    long invitation = invitation(w.tenant, "walk.audit@gmail.com");
    long colleague = staffMember(w.tenant, "access-staff-audit-colleague");
    List<String> wrong = new ArrayList<>();
    int walked = 0;
    for (Operation operation : ContractOperations.ofPeople()) {
      if (!AccessTable.at(Access.OWNER).contains(operation.key())) continue;
      walked++;
      String body =
          switch (operation.key()) {
            case "PUT resellers/{id}/price-tier" -> "{\"priceTierId\":" + w.tier + "}";
            // Days that differ from the stored none, so a save that got through would record.
            case "PUT resellers/{id}/delivery-days" -> "{\"deliveryDays\":[2]}";
            default -> AccessTable.validBody(operation.key());
          };
      var response =
          given()
              .basePath("")
              .contentType("application/json")
              .body(body)
              .request(
                  operation.verb().toUpperCase(),
                  urlIn(w, operation, invitation, colleague)
                      + AccessTable.validQuery(operation.key()));
      if (response.statusCode() != 403) wrong.add(operation.key() + " -> " + response.statusCode());
    }
    assertEquals(AccessTable.at(Access.OWNER).size(), walked);
    assertEquals(List.of(), wrong);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  /** Plan PI8, R1: the reports, with a valid period, in the world's business. */
  private static List<String> reports(World w) {
    String period = "?from=2026-12-01&to=2026-12-31";
    return List.of(
        "/api/exports/orders" + period,
        "/api/exports/sales-by-reseller" + period,
        "/api/exports/sales-by-product" + period,
        "/api/exports/sales-by-date" + period,
        "/api/resellers/" + w.reseller + "/statement" + period);
  }

  @Test
  @TestSecurity(
      user = "access-staff-reports",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-reports")})
  void staffAreRefusedTheReportsWithAValidRequest() throws SQLException {
    World w = world("access-staff-reports-owner", "access-staff-reports");
    for (String url : reports(w)) {
      // The request the web makes: a file asks for text/csv, the statement for its JSON.
      String type = url.startsWith("/api/exports/") ? "text/csv" : "application/json";
      refusedAsOwnerOnly(given().basePath("").accept(type).get(url));
    }
  }

  @Test
  @TestSecurity(
      user = "access-owner-reports",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-reports")})
  void theOwnerReadsTheReportsStaffAreRefused() throws SQLException {
    World w = world("access-owner-reports", "access-owner-reports-staff");
    for (String url : reports(w)) given().basePath("").get(url).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "access-removed-reports",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-reports")})
  void aRemovedStaffMemberIsNotFoundOnTheReports() throws SQLException {
    World w = world("access-removed-reports-owner", "access-removed-reports");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    for (String url : reports(w))
      given().basePath("").get(url).then().statusCode(404).body("detail", is("Not found"));
  }

  /** Plan PI8, R2: the imports. */
  private static final List<String> IMPORTS =
      List.of("POST imports/products", "POST imports/resellers");

  /** The operation's valid body, naming a unit and a branch the world's business has. */
  private static String ofTheWorld(World w, String operation) {
    return AccessTable.validBody(operation)
        .replace("\"branchId\":1,", "\"branchId\":" + w.branch + ",")
        .replace("\"branchId\":1}", "\"branchId\":" + w.branch + "}")
        .replace("\"supplierId\":1,", "\"supplierId\":" + w.supplier + ",")
        .replace("\"variantId\":1,", "\"variantId\":" + w.variant + ",")
        .replace("\"ingredientVariantId\":1,", "\"ingredientVariantId\":" + w.ingredient + ",")
        .replace("\"unitId\":1,", "\"unitId\":" + w.unit + ",");
  }

  /** Plan PI11, Z1: what only the owner does to the stock. */
  private static final List<String> STOCK =
      List.of(
          "POST products/{id}/stock-tracking/start",
          "PUT stock/{variantId}/reorder-point",
          "POST products/{id}/stock-tracking/stop");

  /** The operation with a valid body, on the ids of a business. */
  private static Response stockWalk(World w, String operation) {
    String[] parts = operation.split(" ");
    return given()
        .basePath("")
        .contentType("application/json")
        .body(ofTheWorld(w, operation))
        .request(
            parts[0],
            "/api/"
                + parts[1]
                    .replace("orders/{id}", "orders/" + w.order)
                    .replace("production-runs/{id}", "production-runs/" + w.run)
                    .replace("{id}", String.valueOf(w.product))
                    .replace("{variantId}", String.valueOf(w.variant))
                    .replace("{lotId}", String.valueOf(w.lot))
                + AccessTable.validQuery(operation));
  }

  @Test
  @TestSecurity(
      user = "access-staff-stock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-stock")})
  void staffAreRefusedTheOwnersStockOperationsWhateverTheIdAndNothingIsWritten()
      throws SQLException {
    World w = world("access-staff-stock-owner", "access-staff-stock");
    World other = world("access-staff-stock-other", "access-staff-stock-other-staff");
    String before = everythingOf(w);
    String ofOther = everythingOf(other);
    for (String operation : STOCK)
      for (World ids : List.of(w, other, NOWHERE)) refusedAsOwnerOnly(stockWalk(ids, operation));
    assertEquals(before, everythingOf(w));
    assertEquals(ofOther, everythingOf(other));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "access-owner-stock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-stock")})
  void theOwnerMakesTheStockCallsStaffAreRefused() throws SQLException {
    World w = world("access-owner-stock", "access-owner-stock-staff");
    for (String operation : STOCK) stockWalk(w, operation).then().statusCode(200);
  }

  // Plan PI11, Z1
  @Test
  @TestSecurity(
      user = "access-member-stock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-member-stock")})
  void aStaffMemberMakesEveryStockCallOfAMember() throws SQLException {
    World w = world("access-member-stock-owner", "access-member-stock");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, w.variant, "0");
    }
    for (String operation :
        List.of(
            "GET stock",
            "GET products/{id}/stock",
            "GET stock/{variantId}/movements",
            "GET stock/{variantId}/open-orders"))
      stockWalk(w, operation).then().statusCode(200);
    // The count names 0 as what was on hand, so it comes first.
    for (String operation :
        List.of("POST stock/{variantId}/counts", "POST stock/{variantId}/adjustments"))
      stockWalk(w, operation).then().statusCode(201);
  }

  /** Plan PI12, Z1: what only the owner does with lots. */
  private static final List<String> LOT_SWITCHES =
      List.of(
          "POST products/{id}/lot-tracking/start",
          "POST products/{id}/lot-tracking/stop",
          "PUT lots/{lotId}");

  @Test
  @TestSecurity(
      user = "access-staff-lots",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-lots")})
  void staffAreRefusedTheOwnersLotOperationsWhateverTheIdAndNothingIsWritten()
      throws SQLException {
    World w = world("access-staff-lots-owner", "access-staff-lots");
    World other = world("access-staff-lots-other", "access-staff-lots-other-staff");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, w.variant, "0");
    }
    String before = everythingOf(w);
    String ofOther = everythingOf(other);
    for (String operation : LOT_SWITCHES)
      for (World ids : List.of(w, other, NOWHERE)) refusedAsOwnerOnly(stockWalk(ids, operation));
    assertEquals(before, everythingOf(w));
    assertEquals(ofOther, everythingOf(other));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "access-owner-lots",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-lots")})
  void theOwnerMakesTheLotCallsStaffAreRefused() throws SQLException {
    World w = world("access-owner-lots", "access-owner-lots-staff");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, w.variant, "0");
    }
    for (String operation : LOT_SWITCHES) stockWalk(w, operation).then().statusCode(200);
  }

  /** Plan PI12, Z2: what every member does with lots. */
  private static final List<String> LOTS =
      List.of(
          "GET stock/{variantId}/lots",
          "POST stock/{variantId}/lots",
          "POST stock/{variantId}/sorts",
          "GET orders/{id}/lots",
          "GET lots/expiring",
          "GET lots/{lotId}",
          "GET lots/{lotId}/movements",
          "POST lots/{lotId}/removals",
          "POST lots/{lotId}/counts");

  // Plan PI12, Z1 and Z2: StaffRemovalApiTest leaves the lots to the walks here.
  @Test
  void everyOperationOnLotsIsInOneOfTheirWalks() {
    var walked = new TreeSet<>(LOTS);
    walked.addAll(LOT_SWITCHES);
    var ofLots = new TreeSet<>(AccessTable.LEVELS.keySet());
    ofLots.removeIf(operation -> !operation.contains("lot") && !operation.contains("/sorts"));
    assertEquals(ofLots, walked);
  }

  /** Tracks the world's variant by lot, with 10 of it in its lot and 5 in none. */
  private void trackByLot(World w) throws SQLException {
    try (Connection c = source.getConnection()) {
      StockShop.track(c, w.variant, "15");
      StockShop.lots(c, w.product);
      TestSql.execute(c, "UPDATE stock_lot SET on_hand = 10 WHERE id = ?", w.lot);
    }
  }

  @Test
  @TestSecurity(
      user = "access-member-lots",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-member-lots")})
  void aStaffMemberMakesEveryLotCallOfAMember() throws SQLException {
    World w = world("access-member-lots-owner", "access-member-lots");
    trackByLot(w);
    for (String operation : LOTS)
      stockWalk(w, operation).then().statusCode(operation.startsWith("GET") ? 200 : 201);
  }

  @Test
  @TestSecurity(
      user = "access-removed-lots",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-lots")})
  void aRemovedStaffMemberIsNotFoundOnTheLots() throws SQLException {
    World w = world("access-removed-lots-owner", "access-removed-lots");
    trackByLot(w);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (List<String> operations : List.of(LOTS, LOT_SWITCHES))
      for (String operation : operations)
        stockWalk(w, operation).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  /** Plan PI13, A28: what only the owner does with recipes and what goes into them. */
  private static final List<String> OWNERS_RECIPES =
      List.of(
          "POST products/not-for-sale",
          "PUT products/{id}/variants/{variantId}/recipe",
          "DELETE products/{id}/variants/{variantId}/recipe");

  @Test
  @TestSecurity(
      user = "access-staff-recipes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-recipes")})
  void staffAreRefusedTheOwnersRecipeOperationsWhateverTheIdAndNothingIsWritten()
      throws SQLException {
    World w = world("access-staff-recipes-owner", "access-staff-recipes");
    World other = world("access-staff-recipes-other", "access-staff-recipes-other-staff");
    String before = everythingOf(w);
    String ofOther = everythingOf(other);
    for (String operation : OWNERS_RECIPES)
      for (World ids : List.of(w, other, NOWHERE)) refusedAsOwnerOnly(stockWalk(ids, operation));
    assertEquals(before, everythingOf(w));
    assertEquals(ofOther, everythingOf(other));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "access-owner-recipes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-recipes")})
  void theOwnerMakesTheRecipeCallsStaffAreRefused() throws SQLException {
    World w = world("access-owner-recipes", "access-owner-recipes-staff");
    for (String operation : OWNERS_RECIPES)
      stockWalk(w, operation).then().statusCode(is(oneOf(200, 201, 204)));
  }

  /** Plan PI13, A28 and B25: what every member reads of recipes and does with them. */
  private static final List<String> RECIPES =
      List.of(
          "GET products/{id}/variants/{variantId}/recipe",
          "GET production-run",
          "POST production-runs",
          "GET production-runs",
          "GET production-runs/{id}");

  // Plan PI13, A28 and A29: StaffRemovalApiTest leaves the recipes to the walks here.
  @Test
  void everyOperationOfRecipesIsInOneOfTheirWalks() {
    var walked = new TreeSet<>(OWNERS_RECIPES);
    walked.addAll(RECIPES);
    var ofRecipes = new TreeSet<>(AccessTable.LEVELS.keySet());
    ofRecipes.removeIf(
        operation ->
            !operation.endsWith("/recipe")
                && !operation.contains("not-for-sale")
                && !operation.contains("production"));
    assertEquals(ofRecipes, walked);
  }

  @Test
  @TestSecurity(
      user = "access-member-recipes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-member-recipes")})
  void aStaffMemberReadsTheRecipesAndSaysWhatWasMade() throws SQLException {
    World w = world("access-member-recipes-owner", "access-member-recipes");
    for (String operation : RECIPES)
      stockWalk(w, operation).then().statusCode(operation.startsWith("POST") ? 201 : 200);
  }

  // Plan PI13, A29
  @Test
  @TestSecurity(
      user = "access-removed-recipes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-recipes")})
  void aRemovedStaffMemberIsNotFoundOnTheRecipes() throws SQLException {
    World w = world("access-removed-recipes-owner", "access-removed-recipes");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (List<String> operations : List.of(OWNERS_RECIPES, RECIPES))
      for (String operation : operations)
        stockWalk(w, operation).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  /** Plan PI15, B-Z1: what every member does with the branches. */
  private static final List<String> BRANCHES = List.of("GET branches");

  /** What only the owner does to them. */
  private static final List<String> OWNERS_BRANCHES =
      List.of("POST branches", "PUT branches/{id}", "POST branches/{id}/close",
          "PUT resellers/{id}/branch");

  /** Both, for whom neither is. */
  private static final List<String> ALL_BRANCHES =
      Stream.of(BRANCHES, OWNERS_BRANCHES).flatMap(List::stream).toList();

  @Test
  void everyOperationOfBranchesIsInOneOfTheirWalks() {
    var ofBranches = new TreeSet<>(AccessTable.LEVELS.keySet());
    ofBranches.removeIf(operation -> !operation.contains("branch"));
    assertEquals(ofBranches, new TreeSet<>(ALL_BRANCHES));
  }

  private static Response branchWalk(World w, String operation) {
    return branchWalk(given(), w, operation);
  }

  private static Response branchWalk(RequestSpecification as, World w, String operation) {
    String[] parts = operation.split(" ");
    long id = parts[1].startsWith("resellers/") ? w.reseller : w.branch;
    return as.basePath("")
        .contentType("application/json")
        .body(ofTheWorld(w, operation))
        .request(parts[0], "/api/" + parts[1].replace("{id}", String.valueOf(id)));
  }

  // Plan PI15, B-Z1
  @Test
  @TestSecurity(
      user = "access-staff-branches",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-branches")})
  void staffAreRefusedTheOwnersBranchOperationsWhateverTheIdAndNothingIsWritten()
      throws SQLException {
    World w = world("access-staff-branches-owner", "access-staff-branches");
    World other = world("access-staff-branches-other", "access-staff-branches-other-staff");
    String before = everythingOf(w);
    String ofOther = everythingOf(other);
    for (String operation : OWNERS_BRANCHES)
      for (World ids : List.of(w, other, NOWHERE)) refusedAsOwnerOnly(branchWalk(ids, operation));
    assertEquals(before, everythingOf(w));
    assertEquals(ofOther, everythingOf(other));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "access-owner-branches",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-branches")})
  void theOwnerMakesTheBranchCallsStaffAreRefused() throws SQLException {
    World w = world("access-owner-branches", "access-owner-branches-staff");
    for (String operation : OWNERS_BRANCHES) {
      long empty;
      try (Connection c = source.getConnection()) {
        empty = BranchFixtures.open(c, w.tenant, List.of("For " + operation)).getFirst();
      }
      branchWalk(w.at(empty), operation).then().statusCode(is(oneOf(200, 201)));
    }
  }

  @Test
  @TestSecurity(
      user = "access-member-branches",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-member-branches")})
  void aStaffMemberReadsTheBranches() throws SQLException {
    World w = world("access-member-branches-owner", "access-member-branches");
    for (String operation : BRANCHES) branchWalk(w, operation).then().statusCode(200);
  }

  // Plan PI15, B-Z2
  @Test
  @TestSecurity(
      user = "access-removed-branches",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-branches")})
  void aRemovedStaffMemberIsNotFoundOnTheBranches() throws SQLException {
    World w = world("access-removed-branches-owner", "access-removed-branches");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (String operation : ALL_BRANCHES)
      branchWalk(w, operation).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  // Plan PI15, B-Z2
  @Test
  void neitherNoCredentialNorAResellersLinkReachesTheBranches() throws SQLException {
    World w = world("access-link-branches-owner", "access-link-branches");
    String token;
    try (Connection c = source.getConnection()) {
      token =
          (String)
              TestSql.one(c, "SELECT token FROM reseller WHERE id = ?", w.reseller).get("token");
    }
    String before = everythingOf(w);
    for (String operation : ALL_BRANCHES) {
      branchWalk(w, operation).then().statusCode(401);
      branchWalk(given().header("Authorization", "Bearer " + token), w, operation)
          .then()
          .statusCode(401);
    }
    assertEquals(before, everythingOf(w));
  }

  /** Plan PI15, C-Z1: the transfers, which every member makes and reads. */
  private static final List<String> TRANSFERS = 
      List.of("POST stock/transfers", "GET stock/transfers");

  @Test
  void everyOperationOfTransfersIsInTheirWalk() {
    var ofTransfers = new TreeSet<>(AccessTable.LEVELS.keySet());
    ofTransfers.removeIf(operation -> !operation.contains("transfer"));
    assertEquals(ofTransfers, new TreeSet<>(TRANSFERS));
  }

  /** The operation from the world's branch to another of its business. */
  private static Response transferWalk(
      RequestSpecification as, World w, long to, String operation) {
    String[] parts = operation.split(" ");
    return as.basePath("")
        .contentType("application/json")
        .body(
            ofTheWorld(w, operation)
                .replace("\"fromBranchId\":1,", "\"fromBranchId\":" + w.branch + ",")
                .replace("\"toBranchId\":2,", "\"toBranchId\":" + to + ","))
        .request(parts[0], "/api/" + parts[1]);
  }

  /** Tracks the world's variant with 15 of it, and opens another branch for it to go to. */
  private long somewhereToGo(World w) throws SQLException {
    try (Connection c = source.getConnection()) {
      StockShop.track(c, w.variant, "15");
      return BranchFixtures.cebu(c, w.tenant);
    }
  }

  @Test
  @TestSecurity(
      user = "access-member-transfers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-member-transfers")})
  void aStaffMemberMakesEveryTransferCall() throws SQLException {
    World w = world("access-member-transfers-owner", "access-member-transfers");
    long cebu = somewhereToGo(w);
    for (String operation : TRANSFERS)
      transferWalk(given(), w, cebu, operation)
          .then()
          .statusCode(operation.startsWith("GET") ? 200 : 201);
  }

  @Test
  @TestSecurity(
      user = "access-removed-transfers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-transfers")})
  void aRemovedStaffMemberIsNotFoundOnTheTransfers() throws SQLException {
    World w = world("access-removed-transfers-owner", "access-removed-transfers");
    long cebu = somewhereToGo(w);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (String operation : TRANSFERS)
      transferWalk(given(), w, cebu, operation)
          .then()
          .statusCode(404)
          .body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  @Test
  void neitherNoCredentialNorAResellersLinkReachesTheTransfers() throws SQLException {
    World w = world("access-link-transfers-owner", "access-link-transfers");
    long cebu = somewhereToGo(w);
    String token;
    try (Connection c = source.getConnection()) {
      token =
          (String)
              TestSql.one(c, "SELECT token FROM reseller WHERE id = ?", w.reseller).get("token");
    }
    String before = everythingOf(w);
    for (String operation : TRANSFERS) {
      transferWalk(given(), w, cebu, operation).then().statusCode(401);
      transferWalk(given().header("Authorization", "Bearer " + token), w, cebu, operation)
          .then()
          .statusCode(401);
    }
    assertEquals(before, everythingOf(w));
  }

  /** Plan PI19, A-Z1: a notification is every member's, and a mark their own. */
  private static List<Response> notificationWalk() {
    return NotificationApi.operations().stream()
        .map(
            operation -> {
              String[] parts = operation.split(" ");
              return given()
                  .basePath("")
                  .contentType("application/json")
                  .body(AccessTable.validBody(operation))
                  .request(parts[0], "/api/" + parts[1]);
            })
        .toList();
  }

  @Test
  @TestSecurity(
      user = "access-member-notifications",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-member-notifications")})
  void aStaffMemberMakesEveryCallOfNotifications() throws SQLException {
    world("access-member-notifications-owner", "access-member-notifications");
    for (var answer : notificationWalk()) assertEquals(2, answer.statusCode() / 100);
  }

  @Test
  @TestSecurity(
      user = "access-removed-notifications",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-notifications")})
  void aRemovedStaffMemberIsNotFoundOnTheNotifications() throws SQLException {
    World w = world("access-removed-notifications-owner", "access-removed-notifications");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (var answer : notificationWalk())
      answer.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
    // AccessFilter answered those. Whoever is removed once it let them in gets this far.
    String removed = "access-removed-notifications";
    for (org.junit.jupiter.api.function.Executable change :
        List.<org.junit.jupiter.api.function.Executable>of(
            () -> marks.read(removed, 1), () -> settings.set(removed, true)))
      assertEquals(Refusal.Kind.NOT_FOUND, assertThrows(Refusal.class, change).kind());
    assertEquals(before, everythingOf(w));
  }

  /** Plan PI14, Z1: the suppliers and the purchase orders, all of them the owner's. */
  private static final List<String> PURCHASING =
      List.of(
          "GET suppliers",
          "POST suppliers",
          "PUT suppliers/{id}",
          "GET suppliers/{id}/last-lines",
          "GET purchase-orders",
          "POST purchase-orders",
          "GET purchase-orders/{id}",
          "PUT purchase-orders/{id}",
          "POST purchase-orders/{id}/order",
          "POST purchase-orders/{id}/close",
          "POST purchase-orders/{id}/cancel");

  @Test
  void everyOperationOfPurchasingIsInItsWalk() {
    var ofPurchasing = new TreeSet<>(AccessTable.LEVELS.keySet());
    ofPurchasing.removeIf(
        operation -> !operation.contains("suppliers") && !operation.contains("purchase-orders"));
    assertEquals(ofPurchasing, new TreeSet<>(PURCHASING));
  }

  private static Response purchaseWalk(World w, String operation) {
    return purchaseWalk(w, w.purchaseOrder, operation);
  }

  private static Response purchaseWalk(World w, long purchaseOrder, String operation) {
    String[] parts = operation.split(" ");
    long id = parts[1].startsWith("suppliers") ? w.supplier : purchaseOrder;
    return given()
        .basePath("")
        .contentType("application/json")
        .body(ofTheWorld(w, operation))
        .request(parts[0], "/api/" + parts[1].replace("{id}", String.valueOf(id)));
  }

  // Plan PI14, Z1
  @Test
  @TestSecurity(
      user = "access-staff-purchasing",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-purchasing")})
  void staffAreRefusedPurchasingWhateverTheIdAndNothingIsWritten() throws SQLException {
    World w = world("access-staff-purchasing-owner", "access-staff-purchasing");
    World other = world("access-staff-purchasing-other", "access-staff-purchasing-other-staff");
    String before = everythingOf(w);
    String ofOther = everythingOf(other);
    for (String operation : PURCHASING)
      for (World ids : List.of(w, other, NOWHERE)) refusedAsOwnerOnly(purchaseWalk(ids, operation));
    assertEquals(before, everythingOf(w));
    assertEquals(ofOther, everythingOf(other));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  // Plan PI14, Z1
  @Test
  @TestSecurity(
      user = "access-owner-purchasing",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-purchasing")})
  void theOwnerMakesThePurchasingCallsStaffAreRefused() throws SQLException {
    World w = world("access-owner-purchasing", "access-owner-purchasing-staff");
    for (String operation : PURCHASING)
      purchaseWalk(w, readyFor(w, operation), operation)
          .then()
          .statusCode(is(oneOf(200, 201)));
  }

  /** A purchase order the operation can be made on: what one does to it would refuse the next. */
  private long readyFor(World w, String operation) throws SQLException {
    String status = operation.endsWith("/close") ? "ordered" : "draft";
    try (Connection c = source.getConnection()) {
      return PurchaseFixtures.order(c, w.tenant, w.supplier, w.ingredient, status);
    }
  }

  // Plan PI14, Z2
  @Test
  @TestSecurity(
      user = "access-removed-purchasing",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-purchasing")})
  void aRemovedStaffMemberIsNotFoundOnThePurchasing() throws SQLException {
    World w = world("access-removed-purchasing-owner", "access-removed-purchasing");
    var ready = new java.util.HashMap<String, Long>();
    for (String operation : PURCHASING) ready.put(operation, readyFor(w, operation));
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (String operation : PURCHASING)
      purchaseWalk(w, ready.get(operation), operation)
          .then()
          .statusCode(404)
          .body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  /** Plan PI14, Z4: what every member does with what is ordered. */
  private static final List<String> RECEIVING =
      List.of(
          "GET receiving",
          "GET receiving/{purchaseOrderId}",
          "POST receiving/{purchaseOrderId}/receipts");

  @Test
  void everyOperationOfReceivingIsInItsWalk() {
    var ofReceiving = new TreeSet<>(AccessTable.LEVELS.keySet());
    ofReceiving.removeIf(operation -> !operation.contains("receiving"));
    assertEquals(ofReceiving, new TreeSet<>(RECEIVING));
  }

  /** The operation on a purchase order that is ordered, of the world's ingredient. */
  private Response receivingWalk(World w, long ordered, String operation) throws SQLException {
    String[] parts = operation.split(" ");
    long line;
    try (Connection c = source.getConnection()) {
      line = PurchaseFixtures.lineOf(c, ordered);
    }
    return given()
        .basePath("")
        .contentType("application/json")
        .body(ofTheWorld(w, operation).replace("\"lineId\":1,", "\"lineId\":" + line + ","))
        .request(
            parts[0], "/api/" + parts[1].replace("{purchaseOrderId}", String.valueOf(ordered)));
  }

  private long ordered(World w) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PurchaseFixtures.order(c, w.tenant, w.supplier, w.ingredient, "ordered");
    }
  }

  // Plan PI14, Z4
  @Test
  @TestSecurity(
      user = "access-member-receiving",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-member-receiving")})
  void aStaffMemberMakesEveryCallOfReceiving() throws SQLException {
    World w = world("access-member-receiving-owner", "access-member-receiving");
    long ordered = ordered(w);
    for (String operation : RECEIVING)
      receivingWalk(w, ordered, operation)
          .then()
          .statusCode(operation.startsWith("POST") ? 201 : 200);
  }

  // Plan PI14, Z4
  @Test
  @TestSecurity(
      user = "access-removed-receiving",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-receiving")})
  void aRemovedStaffMemberIsNotFoundOnTheReceiving() throws SQLException {
    World w = world("access-removed-receiving-owner", "access-removed-receiving");
    long ordered = ordered(w);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (String operation : RECEIVING)
      receivingWalk(w, ordered, operation)
          .then()
          .statusCode(404)
          .body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  private static Response importWalk(World w, String operation) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(ofTheWorld(w, operation))
        .post("/api/" + operation.replace("POST ", ""));
  }

  @Test
  @TestSecurity(
      user = "access-staff-imports",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-imports")})
  void staffAreRefusedTheImportsAndNothingIsWritten() throws SQLException {
    World w = world("access-staff-imports-owner", "access-staff-imports");
    String before = everythingOf(w);
    for (String operation : IMPORTS) refusedAsOwnerOnly(importWalk(w, operation));
    assertEquals(before, everythingOf(w));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "access-owner-imports",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-imports")})
  void theOwnerMakesTheImportsStaffAreRefused() throws SQLException {
    World w = world("access-owner-imports", "access-owner-imports-staff");
    String before = everythingOf(w);
    for (String operation : IMPORTS)
      importWalk(w, operation).then().statusCode(201).body("created", is(1));
    assertNotEquals(before, everythingOf(w));
  }

  @Test
  @TestSecurity(
      user = "access-removed-imports",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-imports")})
  void aRemovedStaffMemberIsNotFoundOnTheImports() throws SQLException {
    World w = world("access-removed-imports-owner", "access-removed-imports");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (String operation : IMPORTS)
      importWalk(w, operation).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  /** Plan PI9, S6: the business's units. */
  private static final List<String> UNITS =
      List.of("GET units", "POST units", "PUT units/{id}");

  private static Response unitWalk(World w, String operation) {
    String[] parts = operation.split(" ");
    return given()
        .basePath("")
        .contentType("application/json")
        .body(AccessTable.validBody(operation))
        .request(parts[0], "/api/" + parts[1].replace("{id}", String.valueOf(w.unit)));
  }

  @Test
  @TestSecurity(
      user = "access-staff-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-units")})
  void staffAreRefusedTheUnitsAndNothingIsWritten() throws SQLException {
    World w = world("access-staff-units-owner", "access-staff-units");
    String before = everythingOf(w);
    for (String operation : UNITS) refusedAsOwnerOnly(unitWalk(w, operation));
    assertEquals(before, everythingOf(w));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "access-owner-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-units")})
  void theOwnerMakesTheUnitCallsStaffAreRefused() throws SQLException {
    World w = world("access-owner-units", "access-owner-units-staff");
    for (String operation : UNITS)
      unitWalk(w, operation).then().statusCode(is(oneOf(200, 201)));
  }

  @Test
  @TestSecurity(
      user = "access-removed-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-units")})
  void aRemovedStaffMemberIsNotFoundOnTheUnits() throws SQLException {
    World w = world("access-removed-units-owner", "access-removed-units");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (String operation : UNITS)
      unitWalk(w, operation).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  /** Plan PI9, S7: the units a product is sold by. Plan PI10, S2: the variants they are of. */
  private static final List<String> SELLING_UNITS =
      List.of(
          "POST products/{id}/variants",
          "PUT products/{id}/variants/{variantId}",
          "POST products/{id}/selling-units",
          "PUT products/{id}/selling-units/{sellingUnitId}",
          "PUT products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}",
          "DELETE products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}");

  private static Response sellingUnitWalk(World w, String operation) {
    String[] parts = operation.split(" ");
    return given()
        .basePath("")
        .contentType("application/json")
        .body(ofTheWorld(w, operation))
        .request(
            parts[0],
            "/api/"
                + parts[1]
                    .replace("{id}", String.valueOf(w.product))
                    .replace("{variantId}", String.valueOf(w.variant))
                    .replace("{sellingUnitId}", String.valueOf(w.sellingUnit))
                    .replace("{tierId}", String.valueOf(w.tier)));
  }

  @Test
  @TestSecurity(
      user = "access-staff-selling",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-selling")})
  void staffAreRefusedTheSellingUnitsAndNothingIsWritten() throws SQLException {
    World w = world("access-staff-selling-owner", "access-staff-selling");
    String before = everythingOf(w);
    for (String operation : SELLING_UNITS) refusedAsOwnerOnly(sellingUnitWalk(w, operation));
    assertEquals(before, everythingOf(w));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, w.tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "access-owner-selling",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-selling")})
  void theOwnerMakesTheSellingUnitCallsStaffAreRefused() throws SQLException {
    World w = world("access-owner-selling", "access-owner-selling-staff");
    for (String operation : SELLING_UNITS)
      sellingUnitWalk(w, operation).then().statusCode(is(oneOf(200, 201, 204)));
  }

  @Test
  @TestSecurity(
      user = "access-removed-selling",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-removed-selling")})
  void aRemovedStaffMemberIsNotFoundOnTheSellingUnits() throws SQLException {
    World w = world("access-removed-selling-owner", "access-removed-selling");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_member WHERE tenant_id = ?", w.tenant);
    }
    String before = everythingOf(w);
    for (String operation : SELLING_UNITS)
      sellingUnitWalk(w, operation).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, everythingOf(w));
  }

  /** A payment for the world's reseller, recorded by its owner; its id. */
  private long payment(World w) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentFixtures.payment(c, w.tenant, w.reseller, "100", PaymentShop.TODAY);
    }
  }

  // Plan PI16, A-Z1, T9: refused before the body is read, and the same for any id.
  @Test
  @TestSecurity(
      user = "access-staff-void",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-void")})
  void staffCannotVoidAPayment() throws SQLException {
    World w = world("access-staff-void-owner", "access-staff-void");
    long payment = payment(w);
    String before = everythingOf(w);
    for (long id : List.of(payment, Long.MAX_VALUE))
      for (String body : List.of("{\"reason\":\"Typed twice\"}", "{}", "not JSON"))
        refusedAsOwnerOnly(
            given()
                .basePath("")
                .contentType("application/json")
                .body(body)
                .post("/api/payments/" + id + "/void"));
    assertEquals(before, everythingOf(w));
  }

  @Test
  @TestSecurity(
      user = "access-owner-void",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner-void")})
  void theOwnerVoidsWhatStaffCannot() throws SQLException {
    World w = world("access-owner-void", "access-owner-void-staff");
    PaymentApi.voided(payment(w), "\"Typed twice\"").then().statusCode(200);
  }

  // Plan PI17, A-Z1, T3: the same whether or not the business has an account, and before the body.
  @Test
  @TestSecurity(
      user = "access-staff-online",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-online")})
  void staffAreRefusedThePayMongoAccountAndNothingIsWritten() throws SQLException {
    World w = world("access-staff-online-owner", "access-staff-online");
    for (boolean connected : List.of(false, true)) {
      if (connected)
        try (Connection c = source.getConnection()) {
          TestSql.execute(
              c, OnlineFixtures.CONNECTION, w.tenant, "staff".repeat(4) + "ab", "v1.none.none", null);
        }
      String before = everythingOf(w);
      refusedAsOwnerOnly(OnlineApi.status());
      for (String body : List.of(OnlineApi.body(OnlineApi.testKey('s')), "{}", "not JSON"))
        refusedAsOwnerOnly(OnlineApi.send(body));
      refusedAsOwnerOnly(OnlineApi.disconnect());
      assertEquals(before, everythingOf(w));
    }
  }

  // Plan PI19, C-Z1, T10
  @Test
  @TestSecurity(
      user = "access-staff-sms",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-staff-sms")})
  void staffAreRefusedTheSemaphoreAccountAndTheTextsAndNothingIsWritten() throws SQLException {
    World w = world("access-staff-sms-owner", "access-staff-sms");
    for (boolean connected : List.of(false, true)) {
      if (connected)
        try (Connection c = source.getConnection()) {
          TestSql.execute(
              c, SmsFixtures.CONNECTION, w.tenant, "staff".repeat(4) + "ab", "v1.none.none", null);
        }
      String before = everythingOf(w);
      refusedAsOwnerOnly(SmsApi.status());
      refusedAsOwnerOnly(SmsApi.list(""));
      refusedAsOwnerOnly(SmsApi.list("?limit=zzz"));
      for (String body : List.of(SmsApi.body(FakeSemaphore.key('s')), "{}", "not JSON"))
        refusedAsOwnerOnly(SmsApi.send(body));
      refusedAsOwnerOnly(SmsApi.disconnect());
      assertEquals(before, everythingOf(w));
    }
  }
}
