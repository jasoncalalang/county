package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.body;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.by;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.create;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.created;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.save;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The units a product is sold by, its base unit first (plan PI9, U1 to U9). */
@QuarkusTest
class SellingUnitApiTest {
  @Inject AgroalDataSource source;

  /** A business with a whole unit and a fractional one of its own, beside the three. */
  record Shop(long tenant, long crate, long sack, long pack, long kg, long pc) {}

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      return new Shop(
          tenant,
          UnitFixtures.unit(c, tenant, "Case", false),
          UnitFixtures.unit(c, tenant, "Sack", true),
          UnitFixtures.seeded(c, tenant, "pack"),
          UnitFixtures.seeded(c, tenant, "kg"),
          UnitFixtures.seeded(c, tenant, "pc"));
    }
  }

  /** The units a product is stored with, as {@code "name contains price active"}. */
  private List<String> stored(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SellingUnitFixtures.of(c, product);
    }
  }

  /** The price the release before selling units reads. */
  private BigDecimal legacyPrice(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (BigDecimal)
          TestSql.one(c, "SELECT price FROM product WHERE id = ?", product).get("price");
    }
  }

  private long base(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SellingUnitFixtures.base(c, product);
    }
  }

  // U1
  @Test
  @TestSecurity(
      user = "selling-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-new")})
  void aNewProductIsSoldByItsOwnUnitAlone() throws SQLException {
    Shop s = shop("selling-new");
    long ham =
        create(body("Hamonado", by(s.pack()), "0"))
            .then()
            .statusCode(201)
            .body("sellingUnits.unit", contains("pack"))
            .body("sellingUnits.unitId", contains((int) s.pack()))
            .body("sellingUnits.fractional", contains(false))
            .body("sellingUnits.contains", contains(1))
            .body("sellingUnits.price", contains(120.0f))
            .body("sellingUnits.active", contains(true))
            .extract()
            .jsonPath()
            .getLong("id");
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items[0].sellingUnits.id", contains((int) base(ham)))
        .body("items[0].sellingUnits.unit", contains("pack"));
  }

  // U2
  @Test
  @TestSecurity(
      user = "selling-base-price",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-base-price")})
  void aSavedPriceIsTheBaseUnitsAndTheOldReleasesAlike() throws SQLException {
    Shop s = shop("selling-base-price");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    save(ham, body("Hamonado", by(s.pack()), "0").replace("120", "130.50"))
        .then()
        .statusCode(200)
        .body("price", is(130.5f))
        .body("sellingUnits.price", contains(130.5f))
        .body("sellingUnits.unit", contains("pack"));
    assertEquals(List.of("pack 1 130.50 true"), stored(ham));
    assertEquals(new BigDecimal("130.50"), legacyPrice(ham));
  }
}
