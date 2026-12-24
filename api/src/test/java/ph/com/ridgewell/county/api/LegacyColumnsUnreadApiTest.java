package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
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
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The columns the release before selling units reads are written and never read (plan PI9, L5): a
 * later release stops writing them, so after a rollback to this one they are stale, null or have no
 * row. Each test makes them so for its own business, with the triggers that would repair them off.
 */
@QuarkusTest
class LegacyColumnsUnreadApiTest {
  @Inject AgroalDataSource source;

  private static final Map<String, String> MIRRORS =
      Map.of(
          "product_fill_unit", "product",
          "product_copy_base", "product",
          "tier_price_mirror", "product_tier_price");

  private interface Step {
    void run(Connection c) throws SQLException;
  }

  private static void mirrors(Connection c, String state) throws SQLException {
    for (var mirror : MIRRORS.entrySet())
      TestSql.execute(
          c, "ALTER TABLE " + mirror.getValue() + " " + state + " TRIGGER " + mirror.getKey());
  }

  /** Runs a test with nothing keeping the old columns and the new tables equal. */
  private void unmirrored(Step step) throws SQLException {
    try (Connection c = source.getConnection()) {
      mirrors(c, "DISABLE");
      try {
        step.run(c);
      } finally {
        mirrors(c, "ENABLE");
      }
    }
  }

  /** Runs reads with a product's old columns empty, as the release that stops writing leaves them. */
  private static void emptied(Connection c, long product, Step reads) throws SQLException {
    var before = TestSql.one(c, "SELECT unit, price FROM product WHERE id = ?", product);
    for (String column : List.of("unit", "price"))
      TestSql.execute(c, "ALTER TABLE product ALTER COLUMN " + column + " DROP NOT NULL");
    try {
      TestSql.execute(c, "UPDATE product SET unit = NULL, price = NULL WHERE id = ?", product);
      reads.run(c);
    } finally {
      TestSql.execute(
          c,
          "UPDATE product SET unit = ?, price = ? WHERE id = ?",
          before.get("unit"),
          before.get("price"),
          product);
      for (String column : List.of("unit", "price"))
        TestSql.execute(c, "ALTER TABLE product ALTER COLUMN " + column + " SET NOT NULL");
    }
  }

  /** Another price and another unit's code than the product has. */
  private static void stale(Connection c, long product) throws SQLException {
    TestSql.execute(c, "UPDATE product SET unit = 'kg', price = 7 WHERE id = ?", product);
  }

  private static String ham(String price) {
    return "{\"name\":\"Hamonado\",\"unit\":\"pack\",\"price\":" + price + "}";
  }

  private static void theProductIsShownAt(float price) {
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.price", contains(price))
        .body("items.unit", contains("pack"))
        .body("items.fractional", contains(false))
        .body("items[0].sellingUnits.price", contains(price))
        .body("items[0].sellingUnits.unit", contains("pack"));
  }

  @Test
  @TestSecurity(
      user = "legacy-product",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "legacy-product")})
  void aProductAndTheBeforeOfItsAuditEntryAreReadFromItsBaseUnit() throws SQLException {
    unmirrored(
        c -> {
          long tenant = TestOwners.createBusiness(c, "legacy-product");
          long ham = ProductUnitApiTest.created(ham("120"));
          stale(c, ham);
          theProductIsShownAt(120.0f);
          ProductUnitApiTest.save(ham, ham("135")).then().statusCode(200);
          assertEquals(
              List.of("price 120.00 -> 135.00"),
              AuditRows.changes(c, TestSql.id(AuditRows.last(c, tenant))));
          emptied(c, ham, empty -> theProductIsShownAt(135.0f));
          emptied(
              c,
              ham,
              empty -> {
                ProductUnitApiTest.save(ham, ham("140")).then().statusCode(200);
                assertEquals(
                    List.of("price 135.00 -> 140.00"),
                    AuditRows.changes(empty, TestSql.id(AuditRows.last(empty, tenant))));
              });
        });
  }

  @Test
  @TestSecurity(
      user = "legacy-unit-moved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "legacy-unit-moved")})
  void aNewBaseUnitReachesTheSellingUnitWithNoHelpFromTheMirrors() throws SQLException {
    unmirrored(
        c -> {
          TestOwners.createBusiness(c, "legacy-unit-moved");
          long ham = ProductUnitApiTest.created(ham("120"));
          ProductUnitApiTest.save(ham, ham("99").replace("pack", "kg")).then().statusCode(200);
          assertEquals(List.of("kg 1 99.00 true"), SellingUnitFixtures.of(c, ham));
        });
  }
}
