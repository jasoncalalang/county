package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The owner's own units (plan PI9, N0 to N6). */
@QuarkusTest
class UnitApiTest {
  @Inject AgroalDataSource source;

  static Response units() {
    return given().basePath("").get("/api/units");
  }

  static Response create(String body) {
    return given().basePath("").contentType("application/json").body(body).post("/api/units");
  }

  static String unit(String name, boolean fractional) {
    return "{\"name\":\"" + name + "\",\"fractional\":" + fractional + "}";
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  // N0
  @Test
  @TestSecurity(
      user = "units-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-list")})
  void theListHasTheActiveUnitsByNameThenTheRetiredOnes() throws SQLException {
    long tenant = business("units-list");
    units()
        .then()
        .statusCode(200)
        .body("name", contains("kg", "pack", "pc"))
        .body("fractional", contains(true, false, false))
        .body("active", contains(true, true, true))
        .body("[0].size()", is(4))
        .body("[0].id", notNullValue());
    try (Connection c = source.getConnection()) {
      UnitFixtures.unit(c, tenant, "tray", false);
      long box = UnitFixtures.unit(c, tenant, "box", false);
      UnitFixtures.unit(c, tenant, "crate", false);
      TestSql.execute(
          c, "UPDATE unit SET active = false WHERE id = ? OR name = 'kg' AND tenant_id = ?", box, tenant);
    }
    units()
        .then()
        .statusCode(200)
        .body("name", contains("crate", "pack", "pc", "tray", "box", "kg"))
        .body("active", contains(true, true, true, true, false, false));
  }

  // N0
  @Test
  @TestSecurity(
      user = "units-new-business",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-new-business")})
  void aBusinessTheApiMakesStartsWithTheThreeWithNoHelpFromTheOldReleasesTrigger()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "ALTER TABLE business DISABLE TRIGGER business_seed_units");
      try {
        given()
            .basePath("")
            .contentType("application/json")
            .body(AccessTable.validBody("POST tenants"))
            .post("/api/tenants")
            .then()
            .statusCode(201);
      } finally {
        TestSql.execute(c, "ALTER TABLE business ENABLE TRIGGER business_seed_units");
      }
    }
    units()
        .then()
        .statusCode(200)
        .body("name", contains("kg", "pack", "pc"))
        .body("fractional", contains(true, false, false));
  }

  private List<String> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return UnitFixtures.units(c, tenant);
    }
  }

  // N1
  @Test
  @TestSecurity(
      user = "units-create",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-create")})
  void aNewUnitHasTheTrimmedNameItsFractionsAndIsListedAsActive() throws SQLException {
    long tenant = business("units-create");
    create(unit("  Tray ", false))
        .then()
        .statusCode(201)
        .body("name", is("Tray"))
        .body("fractional", is(false))
        .body("active", is(true))
        .body("id", notNullValue());
    create(unit("g", true)).then().statusCode(201).body("fractional", is(true));
    create(unit("x".repeat(20), false)).then().statusCode(201);
    assertEquals(
        List.of("Tray false true -", "g true true -", "x".repeat(20) + " false true -"),
        stored(tenant).subList(3, 6));
    units().then().body("name", hasItems("Tray", "g", "kg", "pack", "pc"));
  }

  private static void refused(Response response, String field) {
    response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors.keySet()", contains(field));
  }

  /** The names no unit may have, as JSON values. */
  private static final List<String> BAD_NAMES =
      List.of("null", "\"\"", "\"   \"", "\"" + "x".repeat(21) + "\"", "\"Lihim\\u0000\"");

  // N2
  @Test
  @TestSecurity(
      user = "units-create-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-create-refused")})
  void aNameOrFractionsThatDoNotValidateAreRefusedOnTheirFieldAndNothingIsWritten()
      throws SQLException {
    long tenant = business("units-create-refused");
    refused(create("{\"fractional\":false}"), "name");
    for (String name : BAD_NAMES)
      refused(create("{\"name\":" + name + ",\"fractional\":false}"), "name");
    refused(create("{\"name\":\"Lihim\"}"), "fractional");
    for (String fractional : List.of("null", "\"perhaps\"", "{}"))
      refused(create("{\"name\":\"Lihim\",\"fractional\":" + fractional + "}"), "fractional");
    assertEquals(UnitFixtures.SEEDED, stored(tenant));
  }

  // N3
  @Test
  @TestSecurity(
      user = "units-create-taken",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-create-taken")})
  void anActiveUnitsNameInAnyCaseIsTakenAndARetiredOnesIsFree() throws SQLException {
    long tenant = business("units-create-taken");
    create(unit("Tray", false)).then().statusCode(201);
    for (String name : List.of("Tray", "tRAY", " tray "))
      create(unit(name, true))
          .then()
          .statusCode(409)
          .contentType("application/problem+json")
          .body("detail", is("A record with those details already exists"));
    create(unit("PACK", false)).then().statusCode(409);
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE unit SET active = false WHERE tenant_id = ? AND name = 'Tray'", tenant);
    }
    create(unit("Tray", true)).then().statusCode(201);
    assertEquals(
        List.of("Tray false false -", "Tray true true -"), stored(tenant).subList(3, 5));
  }

  // N4
  @Test
  @TestSecurity(
      user = "units-create-most",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-create-most")})
  void theFiftyFirstUnitIsRefusedCountingRetiredOnesAndNothingIsWritten() throws SQLException {
    long tenant = business("units-create-most");
    try (Connection c = source.getConnection()) {
      for (int i = 0; i < 47; i++) UnitFixtures.unit(c, tenant, "u" + i, false);
      TestSql.execute(
          c, "UPDATE unit SET active = false WHERE tenant_id = ? AND name LIKE 'u%'", tenant);
    }
    create(unit("Tray", false))
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", is("A business has at most 50 units"));
    assertEquals(50, stored(tenant).size());
  }

  // G1
  @Test
  @TestSecurity(
      user = "units-no-echo",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-no-echo")})
  void aRefusalDoesNotRepeatTheName() throws SQLException {
    business("units-no-echo");
    create(unit("Lihim", false)).then().statusCode(201);
    for (var response :
        List.of(
            create(unit("lihim", false)),
            create(unit("Lihim" + "x".repeat(20), false)),
            create("{\"name\":\"Lihim\",\"fractional\":\"perhaps\"}")))
      assertFalse(
          response.asString().toLowerCase(java.util.Locale.ROOT).contains("lihim"),
          response.asString());
  }
}
