package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.addTo;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.sellingUnit;
import static ph.com.ridgewell.county.api.VariantApiTest.create;
import static ph.com.ridgewell.county.api.VariantApiTest.newVariant;
import static ph.com.ridgewell.county.api.VariantApiTest.save;
import static ph.com.ridgewell.county.api.VariantApiTest.variant;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The variants of a product across tenants (plan PI10, I1 and I2). */
@QuarkusTest
class VariantIsolationTest {
  @Inject AgroalDataSource source;

  private SizeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SizeShop.make(c, subject);
    }
  }

  private SizeShop another() throws SQLException {
    return shop("variant-iso-a-" + UUID.randomUUID());
  }

  /** The variants of a business and what they are sold by, with its audit entries. */
  private List<Object> stored(SizeShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      List<Object> stored = new ArrayList<>();
      for (String table : List.of("product_variant", "selling_unit", "audit_entry"))
        stored.addAll(
            TestSql.rows(c, "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY id", s.tenant()));
      return stored;
    }
  }

  private static void notFound(Response response) {
    response.then().statusCode(404).body("detail", is("Not found"));
  }

  // I2
  @Test
  @TestSecurity(
      user = "variant-iso-sold",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-iso-sold")})
  void aSellingUnitIsNotAddedToAVariantOfAnotherBusiness() throws SQLException {
    SizeShop a = shop("variant-iso-sold");
    SizeShop b = another();
    var ofA = stored(a);
    var ofB = stored(b);
    String crate = sellingUnit(a.crate(), "24", "2700");
    notFound(addTo(a.ham(), b.large(), crate));
    notFound(addTo(b.ham(), b.large(), crate));
    notFound(addTo(b.ham(), a.large(), crate));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    addTo(a.ham(), a.large(), crate).then().statusCode(201);
  }

  // I1
  @Test
  @TestSecurity(
      user = "variant-iso-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-iso-created")})
  void aVariantIsNotAddedToAProductOfAnotherBusiness() throws SQLException {
    SizeShop a = shop("variant-iso-created");
    SizeShop b = another();
    var ofA = stored(a);
    var ofB = stored(b);
    notFound(create(b.ham(), newVariant("1 kg", "430")));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    create(a.ham(), newVariant("1 kg", "430")).then().statusCode(201);
  }

  // I1
  @Test
  @TestSecurity(
      user = "variant-iso-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-iso-staff")})
  void theStaffOfOneBusinessWriteNothingInAnother() throws SQLException {
    SizeShop a = another();
    SizeShop b = another();
    try (Connection c = source.getConnection()) {
      TestOwners.addStaff(c, a.tenant(), "variant-iso-staff");
    }
    var ofB = stored(b);
    create(b.ham(), newVariant("1 kg", "430")).then().statusCode(403);
    save(b.ham(), b.large(), variant("Half kilo", false)).then().statusCode(403);
    assertEquals(ofB, stored(b));
  }

  // I1
  @Test
  @TestSecurity(
      user = "variant-iso-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-iso-saved")})
  void aVariantOfAnotherBusinessIsNotChanged() throws SQLException {
    SizeShop a = shop("variant-iso-saved");
    SizeShop b = another();
    var ofA = stored(a);
    var ofB = stored(b);
    String retired = variant("Half kilo", false);
    notFound(save(b.ham(), b.large(), retired));
    notFound(save(a.ham(), b.large(), retired));
    notFound(save(b.ham(), a.large(), retired));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    save(a.ham(), a.large(), retired).then().statusCode(200);
  }
}
