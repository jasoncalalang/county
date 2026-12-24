package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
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
}
