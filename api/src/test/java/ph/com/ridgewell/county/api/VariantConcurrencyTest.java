package ph.com.ridgewell.county.api;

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
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Changes to one product's variants at once (plan PI10, C1 to C3 and C5): its lock guards them. */
@QuarkusTest
class VariantConcurrencyTest {
  /** The lock a service takes to write the row; a foreign key's check of it does not wait. */
  private static final String PRODUCT = "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE";

  @Inject AgroalDataSource source;

  private SizeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SizeShop.make(c, subject);
    }
  }

  /** The status of a request that had to wait while another transaction held the product. */
  private int afterTheProduct(long product, Supplier<Response> request) throws Exception {
    return BlockedRequest.whileHeld(
            source, holder -> TestSql.rows(holder, PRODUCT, product), true, request)
        .statusCode();
  }

  // C1
  @Test
  @TestSecurity(
      user = "variant-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-waits")})
  void everyChangeOfAVariantWaitsForItsProduct() throws Exception {
    SizeShop s = shop("variant-waits");
    assertEquals(201, afterTheProduct(s.ham(), () -> create(s.ham(), newVariant("1 kg", "430"))));
    assertEquals(
        200, afterTheProduct(s.ham(), () -> save(s.ham(), s.large(), variant("Half kilo", true))));
    assertEquals(
        201,
        afterTheProduct(
            s.ham(), () -> addTo(s.ham(), s.large(), sellingUnit(s.crate(), "12", "2500"))));
  }

  // C5
  @Test
  @TestSecurity(
      user = "variant-unit-moves",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-unit-moves")})
  void aVariantAddedWhileTheProductsUnitChangesIsSoldByTheNewUnit() throws Exception {
    SizeShop s = shop("variant-unit-moves");
    long kg;
    try (Connection c = source.getConnection()) {
      kg = UnitFixtures.seeded(c, s.tenant(), "kg");
    }
    var added =
        BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(holder, PRODUCT, s.ham());
              TestSql.execute(holder, "UPDATE product SET unit_id = ? WHERE id = ?", kg, s.ham());
              TestSql.execute(
                  holder,
                  "UPDATE selling_unit SET unit_id = ? WHERE id IN (?, ?)",
                  kg,
                  s.smallPack(),
                  s.largePack());
            },
            true,
            () -> create(s.ham(), newVariant("1 kg", "430")));
    assertEquals(201, added.statusCode());
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("kg 1 120.00 true", "kg 1 220.00 true", "kg 1 430.00 true"),
          SellingUnitFixtures.of(c, s.ham()));
    }
  }
}
