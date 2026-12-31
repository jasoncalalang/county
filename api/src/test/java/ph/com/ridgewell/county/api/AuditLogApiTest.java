package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * The owner's audit log (plan PI6, T1 to T5): newest first, paged by a cursor, each entry with who,
 * when, what and the names it refers to as they are now, and nothing a later release wrote.
 */
@QuarkusTest
class AuditLogApiTest {
  @Inject AgroalDataSource source;

  /** The keys of AuditEntryView, and nothing else. */
  static final Set<String> ENTRY_KEYS =
      Set.of(
          "id",
          "at",
          "action",
          "actorName",
          "actorRole",
          "productName",
          "tierName",
          "resellerName",
          "quoteNumber",
          "staffName",
          "invitationId",
          "unitName",
          "sellingUnitUnit",
          "variantLabel",
          "supplierName",
          "purchaseOrderNumber",
          "branchId",
          "changes");

  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  /** An entry written straight into the table, with one reference column or none; its id. */
  static long entry(Connection c, long tenant, long actor, String action, String column, Object value)
      throws SQLException {
    String columns = column == null ? "" : "," + column;
    String values = column == null ? "" : ",?";
    Object[] args = column == null ? new Object[] {tenant, actor, action} : new Object[] {tenant, actor, action, value};
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action"
                + columns
                + ") VALUES (?,now(),?,?"
                + values
                + ") RETURNING id",
            args));
  }

  static void change(Connection c, long tenant, long entry, String field, String from, String to)
      throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO audit_change(tenant_id,entry_id,field,from_value,to_value) VALUES (?,?,?,?,?)",
        tenant,
        entry,
        field,
        from,
        to);
  }

  /** {@code n} settings entries by the business's owner, oldest first; their ids. */
  private List<Long> entries(long tenant, int n) throws SQLException {
    List<Long> ids = new ArrayList<>();
    try (Connection c = source.getConnection()) {
      long owner = AuditRows.owner(c, tenant);
      for (int i = 0; i < n; i++) ids.add(entry(c, tenant, owner, "settings_changed", null, null));
    }
    return ids;
  }

  private static JsonPath page(Map<String, Object> query) {
    return given()
        .basePath("")
        .queryParams(query)
        .get("/api/audit-log")
        .then()
        .statusCode(200)
        .extract()
        .jsonPath();
  }

  private static List<Long> ids(JsonPath page) {
    return page.getList("items.id", Long.class);
  }

  @Test
  @TestSecurity(
      user = "audit-list-empty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-list-empty")})
  void aBusinessWithNoEntryGetsAnEmptyPageAndThenItsEntriesNewestFirst() throws SQLException {
    var shop = shop("audit-list-empty");
    given()
        .basePath("")
        .get("/api/audit-log")
        .then()
        .statusCode(200)
        .header("Cache-Control", containsString("no-store"))
        .body("items", hasSize(0))
        .body("nextCursor", nullValue())
        .body("keySet()", containsInAnyOrder("items", "nextCursor"));
    var ids = entries(shop.tenant(), 3);
    assertEquals(List.of(ids.get(2), ids.get(1), ids.get(0)), ids(page(Map.of())));
  }

  @Test
  @TestSecurity(
      user = "audit-list-wire",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-list-wire")})
  void anEntryOnTheWireNamesWhoWhatAndTheRecordAsItIsNowAndHoldsNoAddressMobileTokenOrUserId()
      throws SQLException {
    var shop = shop("audit-list-wire");
    long owner;
    long staff;
    long tier;
    long quote;
    String token;
    try (Connection c = source.getConnection()) {
      owner = AuditRows.owner(c, shop.tenant());
      TestSql.execute(
          c,
          "UPDATE app_user SET display_name = 'Jason Owner', email = 'jason.owner@gmail.com' WHERE id = ?",
          owner);
      staff = TestOwners.addStaff(c, shop.tenant(), "audit-list-wire-staff");
      TestSql.execute(
          c,
          "UPDATE app_user SET display_name = 'Luz Staff', email = 'luz.staff@gmail.com' WHERE id = ?",
          staff);
      tier =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO price_tier(tenant_id,name) VALUES (?,'Gold') RETURNING id",
                  shop.tenant()));
      quote =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
                      + "total) VALUES (?,?,7,now(),current_date,current_date,120) RETURNING id",
                  shop.tenant(),
                  shop.rosa()));
      token = shop.rosaToken();
    }
    // A product created through the API, then renamed: the log shows the name it has now.
    long product =
        given()
            .basePath("")
            .contentType("application/json")
            .body(
                "{\"name\":\"Tocino\"," + inUnit("pack") + ",\"price\":120,\"active\":true,"
                    + "\"minOrderQuantity\":1}")
            .post("/api/products")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    String injected = "'; drop table audit_entry; --";
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product SET name = ? WHERE id = ?", injected, product);
      entry(c, shop.tenant(), staff, "price_tier_updated", "price_tier_id", tier);
      entry(c, shop.tenant(), staff, "reseller_link_reissued", "reseller_id", shop.rosa());
      entry(c, shop.tenant(), staff, "quote_sent", "quote_id", quote);
      entry(c, shop.tenant(), owner, "staff_invited", "invitation_id", 4242L);
      entry(c, shop.tenant(), owner, "staff_removed", "staff_user_id", staff);
      // The staff member is removed: their entries stay and still name them.
      TestSql.execute(c, "DELETE FROM staff_member WHERE user_id = ?", staff);
    }

    var response = given().basePath("").get("/api/audit-log").then().statusCode(200).extract();
    String body = response.asString();
    var page = response.jsonPath();
    List<Map<String, Object>> items = page.getList("items");
    assertEquals(6, items.size());
    for (var item : items) assertEquals(ENTRY_KEYS, item.keySet());

    var removed = items.get(0);
    assertEquals("staff_removed", removed.get("action"));
    assertEquals("Jason Owner", removed.get("actorName"));
    assertEquals("owner", removed.get("actorRole"));
    assertEquals("Luz Staff", removed.get("staffName"));
    var invited = items.get(1);
    assertEquals("staff_invited", invited.get("action"));
    assertEquals(4242, ((Number) invited.get("invitationId")).intValue());
    var sent = items.get(2);
    assertEquals("quote_sent", sent.get("action"));
    assertEquals("Luz Staff", sent.get("actorName"));
    assertEquals("staff", sent.get("actorRole"));
    assertEquals(7, ((Number) sent.get("quoteNumber")).intValue());
    assertEquals("Rosa", items.get(3).get("resellerName"));
    assertEquals("staff", items.get(3).get("actorRole"));
    assertEquals("Gold", items.get(4).get("tierName"));
    var created = items.get(5);
    assertEquals("product_created", created.get("action"));
    assertEquals(injected, created.get("productName"));
    assertEquals("owner", created.get("actorRole"));
    assertNull(created.get("resellerName"));
    assertEquals(
        List.of(
            Map.of("field", "name", "to", "Tocino"),
            Map.of("field", "unit", "to", "pack"),
            Map.of("field", "price", "to", "120.00"),
            Map.of("field", "active", "to", "true"),
            Map.of("field", "min_order_quantity", "to", "1")),
        page.getList("items[5].changes").stream()
            .map(
                change -> {
                  @SuppressWarnings("unchecked")
                  var map = (Map<String, Object>) change;
                  assertEquals(Set.of("field", "from", "to"), map.keySet());
                  assertNull(map.get("from"));
                  return Map.of("field", map.get("field"), "to", map.get("to"));
                })
            .toList());

    for (String secret :
        List.of(
            "jason.owner@gmail.com",
            "luz.staff@gmail.com",
            "@",
            "9171234567",
            token,
            "actorUserId",
            "tenantId",
            "userId"))
      assertFalse(body.contains(secret), "the log sends " + secret);
    // The injected name did not touch the table.
    try (Connection c = source.getConnection()) {
      assertEquals(6, AuditRows.entries(c, shop.tenant()).size());
    }
  }

  @Test
  @TestSecurity(
      user = "audit-list-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-list-pages")})
  void aCursorWalksEveryEntryOnceAndAChangeBetweenPagesRepeatsAndDropsNothing()
      throws SQLException {
    var shop = shop("audit-list-pages");
    var ids = entries(shop.tenant(), 5);
    List<Long> newestFirst = new ArrayList<>(ids.reversed());

    var first = page(Map.of("limit", 2));
    assertEquals(newestFirst.subList(0, 2), ids(first));
    // A change made between two pages is newer than every position the walk has left.
    entries(shop.tenant(), 1);
    var second = page(Map.of("limit", 2, "after", first.getString("nextCursor")));
    assertEquals(newestFirst.subList(2, 4), ids(second));
    var third = page(Map.of("limit", 2, "after", second.getString("nextCursor")));
    assertEquals(newestFirst.subList(4, 5), ids(third));
    assertNull(third.getString("nextCursor"));

    // Exactly limit left: the page that ends the list says so.
    var exact = page(Map.of("limit", 2, "after", first.getString("nextCursor")));
    assertEquals(2, ids(exact).size());
    var last = page(Map.of("limit", 1, "after", exact.getString("nextCursor")));
    assertEquals(newestFirst.subList(4, 5), ids(last));
    assertNull(last.getString("nextCursor"));
  }

  @Test
  @TestSecurity(
      user = "audit-list-default",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-list-default")})
  void fiftyOneEntriesGiveFiftyAndACursorThenTheLastOne() throws SQLException {
    var shop = shop("audit-list-default");
    var ids = entries(shop.tenant(), 51);
    var first = page(Map.of());
    assertEquals(50, ids(first).size());
    assertEquals(ids.getLast(), ids(first).getFirst());
    var second = page(Map.of("after", first.getString("nextCursor")));
    assertEquals(List.of(ids.getFirst()), ids(second));
    assertNull(second.getString("nextCursor"));
    Set<Long> seen = new TreeSet<>(ids(first));
    seen.addAll(ids(second));
    assertEquals(new TreeSet<>(ids), seen);
  }

  @Test
  @TestSecurity(
      user = "audit-list-newer",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-list-newer")})
  void anActionOrFieldThisReleaseDoesNotKnowIsNotListedAndThePageStillAnswers()
      throws SQLException {
    var shop = shop("audit-list-newer");
    long known;
    try (Connection c = source.getConnection()) {
      long owner = AuditRows.owner(c, shop.tenant());
      known = entry(c, shop.tenant(), owner, "product_updated", "product_id", shop.ham());
      change(c, shop.tenant(), known, "price", "120.00", "130.00");
      change(c, shop.tenant(), known, "colour", "red", "blue");
      entry(c, shop.tenant(), owner, "price_list_imported", null, null);
      entry(c, shop.tenant(), owner, "price_list_imported", null, null);
    }
    var all = page(Map.of());
    assertEquals(List.of(known), ids(all));
    assertEquals(List.of("price"), all.getList("items[0].changes.field"));
    var limited = page(Map.of("limit", 1));
    assertEquals(List.of(known), ids(limited));
    assertNull(limited.getString("nextCursor"));
  }

  /** The actions of each area, as the plan's section 3 places them. */
  static final Map<String, List<String>> AREAS =
      Map.of(
          "catalog",
          List.of(
              "product_created",
              "product_updated",
              "price_tier_created",
              "price_tier_updated",
              "tier_price_set",
              "tier_price_cleared",
              "unit_created",
              "unit_updated"),
          "resellers",
          List.of(
              "reseller_tier_changed",
              "reseller_created",
              "reseller_updated",
              "reseller_blocked",
              "reseller_unblocked",
              "reseller_link_reissued",
              "reseller_delivery_days_changed"),
          "settings",
          List.of(
              "settings_changed",
              "order_window_changed",
              "day_cutoffs_changed",
              "delivery_blackout_set",
              "delivery_blackout_removed"),
          "staff",
          List.of("staff_invited", "staff_invitation_cancelled", "staff_joined", "staff_removed"),
          "quotes",
          List.of("quote_created", "quote_sent", "quote_cancelled"));

  @Test
  @TestSecurity(
      user = "audit-list-areas",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-list-areas")})
  void eachAreaGivesItsOwnActionsOnlyAndKeepsNarrowingAcrossACursor() throws SQLException {
    var shop = shop("audit-list-areas");
    long tier;
    long quote;
    // One entry of each of the 27 actions, the areas interleaved, each naming a record of its kind.
    Map<String, List<Long>> written = new java.util.HashMap<>();
    try (Connection c = source.getConnection()) {
      long owner = AuditRows.owner(c, shop.tenant());
      tier =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO price_tier(tenant_id,name) VALUES (?,'Gold') RETURNING id",
                  shop.tenant()));
      quote =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
                      + "total) VALUES (?,?,7,now(),current_date,current_date,120) RETURNING id",
                  shop.tenant(),
                  shop.rosa()));
      for (int i = 0; i < 8; i++)
        for (var area : List.of("catalog", "resellers", "settings", "staff", "quotes")) {
          var actions = AREAS.get(area);
          if (i >= actions.size()) continue;
          String action = actions.get(i);
          String column =
              switch (area) {
                case "catalog" ->
                    action.startsWith("price_tier")
                        ? "price_tier_id"
                        : action.startsWith("unit") ? "unit_id" : "product_id";
                case "resellers" -> "reseller_id";
                case "quotes" -> "quote_id";
                case "staff" -> action.equals("staff_removed") ? "staff_user_id" : "invitation_id";
                default -> null;
              };
          Object value =
              switch (area) {
                case "catalog" ->
                    action.startsWith("price_tier")
                        ? tier
                        : action.startsWith("unit")
                            ? UnitFixtures.seeded(c, shop.tenant(), "kg")
                            : shop.ham();
                case "resellers" -> shop.rosa();
                case "quotes" -> quote;
                case "staff" -> action.equals("staff_removed") ? owner : 99L;
                default -> null;
              };
          written
              .computeIfAbsent(area, a -> new ArrayList<>())
              .add(entry(c, shop.tenant(), owner, action, column, value));
        }
    }
    assertEquals(27, written.values().stream().mapToInt(List::size).sum());

    for (var area : AREAS.keySet()) {
      List<Long> walked = new ArrayList<>();
      List<String> actions = new ArrayList<>();
      String cursor = null;
      do {
        var page =
            page(
                cursor == null
                    ? Map.of("area", area, "limit", 2)
                    : Map.of("area", area, "limit", 2, "after", cursor));
        walked.addAll(ids(page));
        actions.addAll(page.getList("items.action", String.class));
        cursor = page.getString("nextCursor");
      } while (cursor != null);
      assertEquals(written.get(area).reversed(), walked, area);
      assertTrue(AREAS.get(area).containsAll(actions), area + " lists " + actions);
    }
    assertEquals(27, ids(page(Map.of())).size());
  }

  @Test
  @TestSecurity(
      user = "audit-list-bad-area",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-list-bad-area")})
  void anAreaThatIsNotOneOfTheSixIsRefusedOnTheAreaFieldAndNotRepeated() throws SQLException {
    var shop = shop("audit-list-bad-area");
    entries(shop.tenant(), 1);
    String message = "Use catalog, resellers, settings, staff, quotes or purchasing";
    for (String area :
        List.of("", "Catalog", "CATALOG", " catalog", "prices", "\u0000", "catalog,staff", "x' or '1'='1")) {
      String body =
          given()
              .basePath("")
              .queryParam("area", area)
              .get("/api/audit-log")
              .then()
              .statusCode(422)
              .contentType("application/problem+json")
              .body("errors.area", is(message))
              .body("errors.size()", is(1))
              .extract()
              .asString();
      // As PageParamsApiTest reads it: what was sent is not echoed, unless the message holds it.
      if (area.length() > 3 && !message.contains(area))
        assertFalse(body.contains(area), "the answer repeats " + area);
    }
  }
}
