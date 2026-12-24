package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The units across tenants (plan PI9, I1 and I2): the tenant comes from the caller, never an id. */
@QuarkusTest
class UnitIsolationTest {
  @Inject AgroalDataSource source;

  /** A business with a unit of its own. */
  record Shop(long tenant, long unit) {}

  private Shop shop(String subject, String unit) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      return new Shop(tenant, UnitFixtures.unit(c, tenant, unit, false));
    }
  }

  private Shop another() throws SQLException {
    return shop("unit-iso-a-" + UUID.randomUUID(), "a tray");
  }

  // I1
  @Test
  @TestSecurity(
      user = "unit-iso-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "unit-iso-list")})
  void theListHasNoUnitOfAnotherBusiness() throws SQLException {
    another();
    shop("unit-iso-list", "box");
    UnitApiTest.units().then().statusCode(200).body("name", contains("box", "kg", "pack", "pc"));
  }

  private List<String> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return UnitFixtures.units(c, tenant);
    }
  }

  // I1
  @Test
  @TestSecurity(
      user = "unit-iso-create",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "unit-iso-create")})
  void aBusinessNamedInTheBodyOfANewUnitChangesNothing() throws SQLException {
    Shop a = another();
    Shop b = shop("unit-iso-create", "box");
    var before = stored(a.tenant());
    UnitApiTest.create(
            "{\"name\":\"crate\",\"fractional\":false,\"code\":\"kg\",\"id\":1,\"tenantId\":"
                + a.tenant()
                + "}")
        .then()
        .statusCode(201);
    assertEquals(before, stored(a.tenant()));
    assertEquals("crate false true -", stored(b.tenant()).getLast());
  }

  // I1
  @Test
  @TestSecurity(
      user = "unit-iso-save",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "unit-iso-save")})
  void aUnitOfAnotherBusinessIsNotFoundAndIsUnchanged() throws SQLException {
    Shop a = another();
    Shop b = shop("unit-iso-save", "box");
    var before = stored(a.tenant());
    for (String body : List.of(UnitApiTest.edit("stolen", true), UnitApiTest.edit("a tray", false)))
      UnitApiTest.save(a.unit(), body)
          .then()
          .statusCode(404)
          .body("detail", org.hamcrest.Matchers.is("Not found"));
    assertEquals(before, stored(a.tenant()));
    UnitApiTest.save(b.unit(), UnitApiTest.edit("crate", true)).then().statusCode(200);
    assertEquals("crate false true -", stored(b.tenant()).getLast());
  }
}
