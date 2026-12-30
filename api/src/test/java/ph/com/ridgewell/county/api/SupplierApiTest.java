package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.api.PurchaseApi.acme;
import static ph.com.ridgewell.county.api.PurchaseApi.createSupplier;
import static ph.com.ridgewell.county.api.PurchaseApi.saveSupplier;
import static ph.com.ridgewell.county.api.PurchaseApi.supplier;
import static ph.com.ridgewell.county.api.PurchaseApi.supplierId;
import static ph.com.ridgewell.county.api.PurchaseApi.suppliers;
import static ph.com.ridgewell.county.api.PurchaseApi.with;
import static ph.com.ridgewell.county.api.PurchaseApi.without;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Who the business buys from (plan PI14, S1 to S5 and S9). */
@QuarkusTest
class SupplierApiTest {
  @Inject AgroalDataSource source;

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  // S1
  @Test
  @TestSecurity(
      user = "supplier-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-created")})
  void aSupplierIsAddedWithWhatWasTypedInItsStoredFormAndRecorded() throws SQLException {
    long tenant = business("supplier-created");
    var made =
        createSupplier(acme())
            .then()
            .statusCode(201)
            .body("name", is("Acme Flour"))
            .body("contactName", is("Maria Santos"))
            .body("mobile", is("+639175550101"))
            .body("email", is("orders@acme.example"))
            .body("address", is("12 Mabini St, Pasig"))
            .body("note", is("Calls before noon"))
            .body("active", is(true))
            .extract()
            .jsonPath();
    assertEquals(made.getMap("$"), suppliers().then().extract().jsonPath().getMap("[0]"));
    try (Connection c = source.getConnection()) {
      var entry = AuditRows.only(c, tenant);
      assertEquals("supplier_created", entry.get("action"));
      assertEquals(made.getLong("id"), AuditRows.id(entry, "supplier_id"));
      assertEquals(List.of(), AuditRows.changes(c, TestSql.id(entry)));
    }
  }

  // S1
  @Test
  @TestSecurity(
      user = "supplier-plain",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-plain")})
  void onlyTheNameIsNeeded() throws SQLException {
    business("supplier-plain");
    createSupplier(supplier("Acme"))
        .then()
        .statusCode(201)
        .body("name", is("Acme"))
        .body("contactName", is(""))
        .body("mobile", nullValue())
        .body("email", nullValue())
        .body("address", is(""))
        .body("note", is(""))
        .body("active", is(true));
  }

  // S1
  @Test
  @TestSecurity(
      user = "supplier-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-list")})
  void theSuppliersAreListedByNameWhateverTheirCase() throws SQLException {
    business("supplier-list");
    suppliers().then().statusCode(200).body("$", hasSize(0));
    for (String name : List.of("carlo", "Bayan", "acme"))
      createSupplier(supplier(name)).then().statusCode(201);
    suppliers().then().statusCode(200).body("name", contains("acme", "Bayan", "carlo"));
  }

  // S2
  @Test
  @TestSecurity(
      user = "supplier-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-saved")})
  void aSaveReplacesEveryFieldAndKeepsWhetherItIsActiveWhenThatIsNotSaid() throws SQLException {
    business("supplier-saved");
    long id = createSupplier(acme()).then().statusCode(201).extract().jsonPath().getLong("id");
    Map<String, Object> other = new LinkedHashMap<>();
    other.put("name", "Bayan Mills");
    other.put("contactName", "Jun");
    other.put("mobile", "+639175550202");
    other.put("email", "jun@bayan.example");
    other.put("address", "Marikina");
    other.put("note", "Pays on delivery");
    other.put("active", false);
    var saved = saveSupplier(id, other).then().statusCode(200).extract().jsonPath().getMap("$");
    assertEquals(with(other, "id", (int) id), saved);
    assertEquals(saved, suppliers().then().extract().jsonPath().getMap("[0]"));
    // What is left out is none, but for whether it is active.
    saveSupplier(id, supplier("Bayan Mills"))
        .then()
        .statusCode(200)
        .body("contactName", is(""))
        .body("mobile", nullValue())
        .body("email", nullValue())
        .body("address", is(""))
        .body("note", is(""))
        .body("active", is(false));
    saveSupplier(Long.MAX_VALUE, supplier("Nobody")).then().statusCode(404);
  }

  private static void hasNamesake(Response response) {
    response.then().statusCode(409).body("detail", is("An active supplier already has this name"));
  }

  // S2
  @Test
  @TestSecurity(
      user = "supplier-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-retired")})
  void aRetiredSuppliersNameMayBeTakenAndItIsNotRestoredBesideTheNamesake() throws SQLException {
    business("supplier-retired");
    long first = supplierId("Acme");
    saveSupplier(first, with(supplier("Acme"), "active", false))
        .then()
        .statusCode(200)
        .body("active", is(false));
    suppliers().then().body("name", contains("Acme"));
    long second = supplierId("ACME");
    hasNamesake(saveSupplier(first, with(supplier("Acme"), "active", true)));
    suppliers().then().body("find { it.id == " + first + " }.active", is(false));
    saveSupplier(second, with(supplier("ACME"), "active", false)).then().statusCode(200);
    saveSupplier(first, with(supplier("Acme"), "active", true))
        .then()
        .statusCode(200)
        .body("active", is(true));
  }

  /** A value a field does not take. */
  private record Bad(String field, Object value) {}

  private static final List<Bad> BAD =
      List.of(
          new Bad("name", null),
          new Bad("name", ""),
          new Bad("name", "   "),
          new Bad("name", "N".repeat(81)),
          new Bad("contactName", "C".repeat(81)),
          new Bad("mobile", ""),
          new Bad("mobile", "0917 555"),
          new Bad("mobile", "02 8123 4567"),
          new Bad("mobile", "call Maria"),
          new Bad("email", ""),
          new Bad("email", "not-an-address"),
          new Bad("email", "maria@localhost"),
          new Bad("email", "m".repeat(60) + "@" + "a".repeat(190) + ".example"),
          new Bad("address", "A".repeat(201)),
          new Bad("note", "T".repeat(201)));

  private static void refusedOn(Response response, Bad bad) {
    String body =
        response
            .then()
            .statusCode(422)
            .contentType("application/problem+json")
            .body("errors.keySet()", contains(bad.field()))
            .extract()
            .asString();
    if (bad.value() instanceof String text && text.length() > 3 && !text.isBlank())
      assertFalse(body.contains(text), "the answer repeats what was typed in " + bad.field());
  }

  // S3
  @Test
  @TestSecurity(
      user = "supplier-bad",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-bad")})
  void whatAFieldDoesNotTakeIsRefusedOnThatFieldAndNothingIsSaved() throws SQLException {
    long tenant = business("supplier-bad");
    var stored =
        createSupplier(acme()).then().statusCode(201).extract().jsonPath().getMap("$");
    long id = ((Number) stored.get("id")).longValue();
    for (Bad bad : BAD) {
      refusedOn(createSupplier(with(acme(), bad.field(), bad.value())), bad);
      refusedOn(saveSupplier(id, with(acme(), bad.field(), bad.value())), bad);
    }
    refusedOn(createSupplier(without(acme(), "name")), new Bad("name", null));
    refusedOn(saveSupplier(id, with(acme(), "active", "perhaps")), new Bad("active", "perhaps"));
    assertEquals(List.of(stored), suppliers().then().extract().jsonPath().getList("$"));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("supplier_created"), AuditRows.actions(c, tenant));
    }
  }

  // S3
  @Test
  @TestSecurity(
      user = "supplier-longest",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-longest")})
  void theLongestOfEveryFieldIsTaken() throws SQLException {
    business("supplier-longest");
    var longest = acme();
    longest.put("name", "N".repeat(80));
    longest.put("contactName", "C".repeat(80));
    longest.put("email", "m".repeat(60) + "@" + "a".repeat(185) + ".example");
    longest.put("address", "A".repeat(200));
    longest.put("note", "T".repeat(200));
    createSupplier(longest).then().statusCode(201).body("email.length()", is(254));
  }

  // S4
  @Test
  @TestSecurity(
      user = "supplier-namesake",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-namesake")})
  void anActiveSupplierOfTheSameNameInAnyCaseIsRefused() throws SQLException {
    business("supplier-namesake");
    supplierId("Acme");
    long other = supplierId("Bayan");
    hasNamesake(createSupplier(supplier(" aCME ")));
    hasNamesake(saveSupplier(other, supplier("ACME")));
    suppliers().then().body("name", contains("Acme", "Bayan"));
    // Its own name in another case is not a namesake.
    saveSupplier(other, supplier("BAYAN")).then().statusCode(200).body("name", is("BAYAN"));
  }

  // S5
  @Test
  @TestSecurity(
      user = "supplier-cap",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-cap")})
  void theTwoHundredAndFirstSupplierIsRefusedRetiredOnesIncluded() throws SQLException {
    long tenant = business("supplier-cap");
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "INSERT INTO supplier(tenant_id,name,active) SELECT ?, 'Supplier ' || n, n > 100 FROM"
              + " generate_series(1, 199) n",
          tenant);
    }
    supplierId("The last one");
    createSupplier(supplier("One more"))
        .then()
        .statusCode(409)
        .body("detail", is("A business has at most 200 suppliers"));
    suppliers().then().body("$", hasSize(200));
  }

  // S8
  @Test
  @TestSecurity(
      user = "supplier-headers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-headers")})
  void noAnswerAboutASupplierIsKeptOrTellsWhereItWasReadFrom() throws SQLException {
    business("supplier-headers");
    long id = supplierId("Acme");
    for (var answer :
        List.of(suppliers(), createSupplier(supplier("Bayan")), saveSupplier(id, acme())))
      answer
          .then()
          .header("Cache-Control", is("no-store"))
          .header("Referrer-Policy", is("no-referrer"));
  }

  // S9
  @Test
  @TestSecurity(
      user = "supplier-kept",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "supplier-kept")})
  void aRetiredSupplierKeepsItsPurchaseOrders() throws SQLException {
    PurchaseShop s;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "supplier-kept");
    }
    long order = PurchaseApi.orderId(PurchaseApi.order(s.supplier(), s.tenSacks()));
    var before = PurchaseApi.readOrder(order).then().statusCode(200).extract().asString();
    saveSupplier(s.supplier(), with(supplier("Acme"), "active", false)).then().statusCode(200);
    assertEquals(before, PurchaseApi.readOrder(order).then().statusCode(200).extract().asString());
  }
}
