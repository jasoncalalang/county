package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.PurchaseApi.acme;
import static ph.com.ridgewell.county.api.PurchaseApi.createSupplier;
import static ph.com.ridgewell.county.api.PurchaseApi.supplier;
import static ph.com.ridgewell.county.api.PurchaseApi.suppliers;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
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
}
