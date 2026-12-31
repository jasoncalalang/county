package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static java.util.stream.Collectors.joining;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** The branches of a business over HTTP (plan PI15, B-BR1 to B-BR6). */
@QuarkusTest
class BranchApiTest {
  private static final Instant AT = manila("2026-11-16T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  // B-BR1
  @Test
  @TestSecurity(
      user = "branch-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-new")})
  void aNewBusinessHasOneOpenBranchWithItsCutoffAndDays() {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Santos\",\"cutoff\":\"15:30\",\"deliveryDays\":[2,4]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
    BranchApi.list()
        .then()
        .statusCode(200)
        .body("name", contains("Main"))
        .body("cutoff", contains("15:30:00"))
        .body("deliveryDays[0]", contains(2, 4))
        .body("active", contains(true))
        .body("collect { it.first }", contains(true));
  }

  // B-BR1
  @Test
  @TestSecurity(
      user = "branch-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-list")})
  void theBranchesAreListedAsTheyWereAddedClosedOnesTooAndNoneOfAnotherBusiness()
      throws SQLException {
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "branch-list");
      BranchFixtures.cebu(c, TestOwners.createBusiness(c, "branch-list-" + UUID.randomUUID()));
      main = BranchFixtures.first(c, tenant);
      cebu = BranchFixtures.cebu(c, tenant);
      BranchFixtures.close(c, cebu);
      TestSql.execute(c, "UPDATE branch SET name = 'Warehouse' WHERE id = ?", main);
    }
    BranchApi.list()
        .then()
        .statusCode(200)
        .body("id", contains((int) main, (int) cebu))
        .body("name", contains("Warehouse", "Cebu"))
        .body("cutoff", contains("16:00:00", "14:00:00"))
        .body("deliveryDays[1]", contains(6, 7))
        .body("active", contains(true, false))
        .body("collect { it.first }", contains(true, false));
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  // B-BR2
  @Test
  @TestSecurity(
      user = "branch-add",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-add")})
  void aNewBranchDeliversAsTheFirstDoesAndHasNoStock() throws SQLException {
    clock.pin(AT);
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-add");
      StockShop.track(c, s.small(), "40");
      long main = BranchFixtures.first(c, s.tenant());
      BranchFixtures.calendar(c, main, "15:30", "{1,3,5}");
      BranchFixtures.cutoff(c, main, 5, "11:00");
      for (String date : List.of("2026-11-15", "2026-11-16", "2026-12-25"))
        BranchFixtures.closeDay(c, main, date);
      TestSql.execute(
          c, "UPDATE delivery_blackout SET label = 'Closed' WHERE tenant_id = ?", s.tenant());
      // Another branch's is not what a new one starts with.
      BranchFixtures.cutoff(c, BranchFixtures.cebu(c, s.tenant()), 6, "09:00");
    }
    long davao =
        BranchApi.add(" Davao ")
            .then()
            .statusCode(201)
            .body("name", is("Davao"))
            .body("cutoff", is("15:30:00"))
            .body("deliveryDays", contains(1, 3, 5))
            .body("active", is(true))
            .body("first", is(false))
            .extract()
            .jsonPath()
            .getLong("id");
    BranchApi.list().then().body("name", contains("Main", "Cebu", "Davao"));
    try (Connection c = source.getConnection()) {
      // The day before the 16th in Manila is over and is not copied.
      assertEquals(
          List.of("2026-11-16", "2026-12-25", "5=11:00:00"), BranchFixtures.rowsOf(c, davao));
      assertEquals(
          List.of(Map.of("label", "Closed")),
          TestSql.rows(
              c, "SELECT DISTINCT label FROM delivery_blackout WHERE branch_id = ?", davao));
      assertEquals("0", BranchFixtures.onHand(c, davao, s.small()));
      var entry = AuditRows.only(c, s.tenant());
      assertEquals("branch_created", entry.get("action"));
      assertEquals(davao, AuditRows.id(entry, "branch_id"));
      assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, AuditRows.instant(entry.get("at")));
      assertEquals(
          List.of(
              "name null -> Davao", "cutoff null -> 15:30", "delivery_days null -> 1,3,5"),
          AuditRows.changes(c, TestSql.id(entry)));
    }
  }

  private void refusedAndNothingWritten(
      long tenant, int status, String said, List<String> names) throws SQLException {
    List<String> before;
    try (Connection c = source.getConnection()) {
      before = BranchFixtures.all(c, tenant);
    }
    for (String name : names) {
      var answer = BranchApi.add(name);
      answer.then().statusCode(status).contentType("application/problem+json");
      assertEquals(
          said,
          status == 409 ? answer.path("detail") : answer.path("errors").toString(),
          "of " + name);
      assertFalse(answer.asString().contains("Cebuana"), answer.asString());
    }
    try (Connection c = source.getConnection()) {
      assertEquals(before, BranchFixtures.all(c, tenant));
      assertEquals(List.of(), AuditRows.entries(c, tenant));
    }
  }

  // B-BR3
  @Test
  @TestSecurity(
      user = "branch-name",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-name")})
  void aBranchNeedsANameOfItsOwnAmongTheOpenOnes() throws SQLException {
    long tenant = business("branch-name");
    refusedAndNothingWritten(
        tenant, 422, "{name=Enter a name}", List.of("\u200b", "\u00a0"));
    refusedAndNothingWritten(
        tenant, 422, "{name=must not be blank}", List.of("", "  "));
    refusedAndNothingWritten(
        tenant,
        422,
        "{name=size must be between 0 and 40}",
        List.of("Cebuana " + "x".repeat(33)));
    refusedAndNothingWritten(
        tenant, 409, "An open branch already has this name", List.of("main", " MAIN "));
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, BranchFixtures.cebu(c, tenant));
    }
    BranchApi.add("Cebu").then().statusCode(201);
    BranchApi.add("x".repeat(40)).then().statusCode(201);
  }

  // B-BR3
  @Test
  @TestSecurity(
      user = "branch-open-limit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-open-limit")})
  void aBusinessHasTenOpenBranchesAtMost() throws SQLException {
    long tenant = business("branch-open-limit");
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, BranchFixtures.cebu(c, tenant));
      BranchFixtures.open(c, tenant, List.of("B", "C", "D", "E", "F", "G", "H", "I", "J"));
    }
    refusedAndNothingWritten(
        tenant, 409, "A business has at most 10 open branches", List.of("Davao"));
  }

  // B-BR3
  @Test
  @TestSecurity(
      user = "branch-all-limit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-all-limit")})
  void aBusinessHasTwentyBranchesInAllAtMost() throws SQLException {
    long tenant = business("branch-all-limit");
    try (Connection c = source.getConnection()) {
      for (int i = 0; i < 18; i++) BranchFixtures.close(c, BranchFixtures.cebu(c, tenant));
    }
    BranchApi.add("Davao").then().statusCode(201);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE branch SET active = false WHERE name = 'Davao'");
    }
    var answer = BranchApi.add("Iloilo");
    answer
        .then()
        .statusCode(409)
        .body("detail", is("A business has at most 20 branches, closed ones included"));
    try (Connection c = source.getConnection()) {
      assertEquals(20, BranchFixtures.all(c, tenant).size());
    }
  }

  // B-BR4
  @Test
  @TestSecurity(
      user = "branch-edit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-edit")})
  void anEditSavesTheNameCutoffAndDaysAndRecordsWhatChanged() throws SQLException {
    clock.pin(AT);
    long tenant = business("branch-edit");
    long cebu;
    String main;
    try (Connection c = source.getConnection()) {
      cebu = BranchFixtures.cebu(c, tenant);
      BranchFixtures.cutoff(c, cebu, 5, "11:00");
      main = BranchFixtures.all(c, tenant).getFirst();
    }
    BranchApi.edit(cebu, BranchApi.edited(" Cebu City ", "14:00", "[7,5]"))
        .then()
        .statusCode(200)
        .body("id", is((int) cebu))
        .body("name", is("Cebu City"))
        .body("cutoff", is("14:00:00"))
        .body("deliveryDays", containsInAnyOrder(5, 7))
        .body("active", is(true))
        .body("first", is(false));
    BranchApi.edit(cebu, BranchApi.edited("Cebu City", "14:00", "[5,7]"))
        .then()
        .statusCode(200);
    // Its own name is not taken.
    BranchApi.edit(cebu, BranchApi.edited("CEBU CITY", "13:30", "[5,7]"))
        .then()
        .statusCode(200)
        .body("name", is("CEBU CITY"));
    try (Connection c = source.getConnection()) {
      assertEquals(main, BranchFixtures.all(c, tenant).getFirst());
      assertEquals(List.of("5=11:00:00"), BranchFixtures.rowsOf(c, cebu));
      List<String> changes = new ArrayList<>();
      for (var entry : AuditRows.entries(c, tenant)) {
        assertEquals("branch_updated", entry.get("action"));
        assertEquals(cebu, AuditRows.id(entry, "branch_id"));
        assertEquals(AT, AuditRows.instant(entry.get("at")));
        changes.addAll(AuditRows.changes(c, TestSql.id(entry)));
      }
      assertEquals(
          List.of(
              "name Cebu -> Cebu City", "delivery_days 6,7 -> 5,7",
              "name Cebu City -> CEBU CITY", "cutoff 14:00 -> 13:30"),
          changes);
    }
  }

  // B-BR4
  @Test
  @TestSecurity(
      user = "branch-edit-first",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-edit-first")})
  void anEditOfTheFirstBranchIsWhatTheSettingsSay() throws SQLException {
    long tenant = business("branch-edit-first");
    long main;
    String name;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, tenant);
      BranchFixtures.cebu(c, tenant);
      name =
          (String) TestSql.one(c, "SELECT name FROM business WHERE id = ?", tenant).get("name");
    }
    BranchApi.edit(main, BranchApi.edited("Warehouse", "13:15", "[2,4]"))
        .then()
        .statusCode(200)
        .body("name", is("Warehouse"))
        .body("find { it.key == 'first' }.value", is(true));
    given()
        .basePath("")
        .get("/api/settings")
        .then()
        .statusCode(200)
        .body("name", is(name))
        .body("cutoff", is("13:15:00"))
        .body("deliveryDays", contains(2, 4));
    try (Connection c = source.getConnection()) {
      assertEquals("13:15:00 {2,4}", BranchFixtures.calendarOf(c, "business", tenant));
      assertEquals(List.of("branch_updated"), AuditRows.actions(c, tenant));
    }
  }

  // B-BR4
  @Test
  @TestSecurity(
      user = "branch-edit-bad",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-edit-bad")})
  void eachBadValueOfAnEditIsRefusedOnItsFieldAndNothingIsSaved() throws SQLException {
    long tenant = business("branch-edit-bad");
    long cebu;
    List<String> before;
    try (Connection c = source.getConnection()) {
      cebu = BranchFixtures.cebu(c, tenant);
      before = BranchFixtures.all(c, tenant);
    }
    Map<String, String> bad = new LinkedHashMap<>();
    bad.put(BranchApi.edited(" ", "14:00", "[6]"), "name");
    bad.put(BranchApi.edited("\u200b", "14:00", "[6]"), "name");
    bad.put(BranchApi.edited("Cebuana " + "x".repeat(33), "14:00", "[6]"), "name");
    bad.put("{\"cutoff\":\"14:00\",\"deliveryDays\":[6]}", "name");
    bad.put(BranchApi.edited("Cebu", "25:00", "[6]"), "cutoff");
    bad.put(BranchApi.edited("Cebu", "Cebuana", "[6]"), "cutoff");
    bad.put("{\"name\":\"Cebu\",\"deliveryDays\":[6]}", "cutoff");
    bad.put(BranchApi.edited("Cebu", "14:00", "[]"), "deliveryDays");
    bad.put(BranchApi.edited("Cebu", "14:00", "[0]"), "deliveryDays");
    bad.put(BranchApi.edited("Cebu", "14:00", "[6,8]"), "deliveryDays");
    bad.put("{\"name\":\"Cebu\",\"cutoff\":\"14:00\"}", "deliveryDays");
    Map<String, String> answered = new LinkedHashMap<>();
    for (String body : bad.keySet()) {
      var answer = BranchApi.edit(cebu, body);
      Map<String, String> errors =
          answer.statusCode() == 422 ? answer.jsonPath().getMap("errors") : Map.of();
      answered.put(
          body,
          errors.keySet().stream().map(key -> key.replaceAll("\\[.*", "")).collect(joining())
              + (answer.asString().contains("Cebuana") ? " repeated" : ""));
    }
    assertEquals(bad, answered);
    try (Connection c = source.getConnection()) {
      assertEquals(before, BranchFixtures.all(c, tenant));
      assertEquals(List.of(), AuditRows.entries(c, tenant));
    }
  }

  // B-BR4
  @Test
  @TestSecurity(
      user = "branch-edit-conflict",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-edit-conflict")})
  void aClosedBranchIsNotEditedAndAnOpenOneTakesNoOthersName() throws SQLException {
    long tenant = business("branch-edit-conflict");
    long cebu;
    long davao;
    List<String> before;
    try (Connection c = source.getConnection()) {
      cebu = BranchFixtures.cebu(c, tenant);
      BranchFixtures.close(c, cebu);
      BranchFixtures.open(c, tenant, List.of("Davao"));
      davao =
          TestSql.id(TestSql.one(c, "SELECT max(id) AS id FROM branch WHERE tenant_id = ?", tenant));
      before = BranchFixtures.all(c, tenant);
    }
    BranchApi.edit(cebu, BranchApi.edited("Cebu", "15:00", "[6]"))
        .then()
        .statusCode(409)
        .body("detail", is("This branch is closed"));
    BranchApi.edit(davao, BranchApi.edited("main", "15:00", "[6]"))
        .then()
        .statusCode(409)
        .body("detail", is("An open branch already has this name"));
    try (Connection c = source.getConnection()) {
      assertEquals(before, BranchFixtures.all(c, tenant));
      assertEquals(List.of(), AuditRows.entries(c, tenant));
    }
    // The name of a closed branch is free.
    BranchApi.edit(davao, BranchApi.edited("Cebu", "15:00", "[6]")).then().statusCode(200);
  }

  // B-BR5
  @Test
  @TestSecurity(
      user = "branch-close",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-close")})
  void anEmptyBranchIsClosedOnceAndItsNameIsFree() throws SQLException {
    clock.pin(AT);
    StockShop s;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-close");
      cebu = BranchFixtures.cebu(c, s.tenant());
      // What is not tracked does not keep it open, and neither does what another branch has.
      TestSql.execute(
          c,
          "UPDATE stock_level SET on_hand = 3 WHERE id = ?",
          BranchFixtures.level(c, cebu, s.loose()));
      BranchFixtures.stock(c, BranchFixtures.first(c, s.tenant()), s.small(), "9");
      s.order(c, "placed", StockShop.line(s.smallPack(), "1"));
      // Nor do an order and a purchase order that have ended.
      BranchFixtures.move(c, s.ben(), cebu);
      for (String ended : List.of("delivered", "cancelled"))
        s.order(c, s.ben(), 1, ended, StockShop.line(s.smallPack(), "1"));
      BranchFixtures.move(c, s.ben(), BranchFixtures.first(c, s.tenant()));
      long acme = PurchaseFixtures.supplier(c, s.tenant(), "Acme");
      for (String ended : List.of("closed", "cancelled"))
        BranchFixtures.at(
            c,
            "purchase_order",
            PurchaseFixtures.order(c, s.tenant(), acme, s.small(), ended),
            cebu);
    }
    BranchApi.close(cebu)
        .then()
        .statusCode(200)
        .body("id", is((int) cebu))
        .body("name", is("Cebu"))
        .body("active", is(false));
    BranchApi.close(cebu).then().statusCode(409).body("detail", is("This branch is closed"));
    BranchApi.list().then().body("name", contains("Main", "Cebu")).body("active", contains(true, false));
    try (Connection c = source.getConnection()) {
      var entry = AuditRows.only(c, s.tenant());
      assertEquals("branch_closed", entry.get("action"));
      assertEquals(cebu, AuditRows.id(entry, "branch_id"));
      assertEquals(AT, AuditRows.instant(entry.get("at")));
      assertEquals(List.of(), AuditRows.changes(c, TestSql.id(entry)));
    }
    BranchApi.add("Cebu").then().statusCode(201);
  }

  /** What is put at a branch that then stays open. */
  private interface Occupied {
    void by(Connection c, StockShop s, long branch) throws SQLException;
  }

  private static Occupied ordered(String status) {
    return (c, s, branch) -> {
      BranchFixtures.move(c, s.ben(), branch);
      s.order(c, s.ben(), 1, status, StockShop.line(s.smallPack(), "1"));
      BranchFixtures.move(c, s.ben(), BranchFixtures.first(c, s.tenant()));
    };
  }

  private static Occupied purchased(String status) {
    return (c, s, branch) ->
        BranchFixtures.at(
            c,
            "purchase_order",
            PurchaseFixtures.order(
                c,
                s.tenant(),
                PurchaseFixtures.supplier(c, s.tenant(), "Acme " + status),
                s.small(),
                status),
            branch);
  }

  // B-BR6
  @Test
  @TestSecurity(
      user = "branch-blocked",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-blocked")})
  void aBranchWithAnythingAtItIsNotClosedAndTheOwnerIsToldWhatItIs() throws SQLException {
    String resellers = "This branch still has resellers: move them to another branch first";
    String orders = "This branch still has open orders: deliver or cancel them first";
    String purchases = "This branch still has open purchase orders: close or cancel them first";
    String stock = "This branch still has stock: bring every count and every lot to 0 first";
    Map<String, Occupied> occupied = new LinkedHashMap<>();
    Map<String, String> expected = new LinkedHashMap<>();
    occupied.put("a reseller", (c, s, branch) -> BranchFixtures.move(c, s.ben(), branch));
    expected.put("a reseller", resellers);
    occupied.put(
        "a blocked reseller",
        (c, s, branch) -> {
          BranchFixtures.move(c, s.rosa(), branch);
          TestSql.execute(c, "UPDATE reseller SET status = 'blocked' WHERE id = ?", s.rosa());
        });
    expected.put("a blocked reseller", resellers);
    for (String status : List.of("placed", "confirmed")) {
      occupied.put(status, ordered(status));
      expected.put(status, orders);
    }
    for (String status : List.of("draft", "ordered")) {
      occupied.put(status, purchased(status));
      expected.put(status, purchases);
    }
    for (String onHand : List.of("5", "-2")) {
      occupied.put(
          onHand, (c, s, branch) -> BranchFixtures.stock(c, branch, s.small(), onHand));
      expected.put(onHand, stock);
    }
    occupied.put(
        "a lot of 5 with -5 in no lot",
        (c, s, branch) -> {
          BranchFixtures.stock(c, branch, s.large(), "-5");
          StockShop.lots(c, s.tocino());
          StockShop.lotAt(c, BranchFixtures.level(c, branch, s.large()), "A1", null, "5");
        });
    expected.put("a lot of 5 with -5 in no lot", stock);

    StockShop s;
    long main;
    Map<String, Long> branches = new LinkedHashMap<>();
    List<String> before;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-blocked");
      main = BranchFixtures.first(c, s.tenant());
      for (var each : occupied.entrySet()) {
        long branch = BranchFixtures.open(c, s.tenant(), List.of(each.getKey())).getFirst();
        each.getValue().by(c, s, branch);
        branches.put(each.getKey(), branch);
      }
      before = BranchFixtures.all(c, s.tenant());
    }
    branches.put("the first", main);
    expected.put("the first", "The first branch is always open");
    Map<String, String> answered = new LinkedHashMap<>();
    for (var each : branches.entrySet()) {
      var answer = BranchApi.close(each.getValue());
      answered.put(
          each.getKey(),
          answer.statusCode() == 409 ? answer.path("detail") : "status " + answer.statusCode());
    }
    assertEquals(expected, answered);
    try (Connection c = source.getConnection()) {
      assertEquals(before, BranchFixtures.all(c, s.tenant()));
      assertEquals(List.of(), AuditRows.entries(c, s.tenant()));
    }
  }
}
