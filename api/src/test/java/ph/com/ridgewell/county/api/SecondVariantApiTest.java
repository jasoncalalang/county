package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.add;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.sellingUnit;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.of;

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

/**
 * A product with two variants, as a later release makes them and a rollback to this one meets
 * (plan PI9, U10): its base unit is that of its first variant, and nothing asserts there is one.
 */
@QuarkusTest
class SecondVariantApiTest {
  @Inject AgroalDataSource source;

  /** The second variant's base unit at 55.00 and, for ham, its Box of 6 at 300.00. */
  record Second(long base, long box) {}

  private interface Step {
    void run(Connection c, CaseShop s, Second second) throws SQLException;
  }

  private static long variant(Connection c, long product) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO product_variant(tenant_id,product_id) SELECT tenant_id, id FROM product"
                + " WHERE id = ? RETURNING id",
            product));
  }

  private static long sold(Connection c, long variant, long unit, int contains, String price)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO selling_unit(tenant_id,variant_id,unit_id,contains,price) SELECT"
                + " tenant_id, id, ?, ?, ?::numeric FROM product_variant WHERE id = ? RETURNING id",
            unit,
            contains,
            price,
            variant));
  }

  /** Runs a test on a shop whose ham and rice have a second variant, and takes both away. */
  private void withSecondVariants(String subject, Step step) throws SQLException {
    try (Connection c = source.getConnection()) {
      CaseShop s = CaseShop.make(c, subject);
      TestSql.execute(
          c, "ALTER TABLE product_variant DROP CONSTRAINT product_variant_one_per_product");
      try {
        long ham = variant(c, s.ham());
        long base = sold(c, ham, UnitFixtures.seeded(c, s.tenant(), "pack"), 1, "55");
        long box = sold(c, ham, UnitFixtures.unit(c, s.tenant(), "Box", false), 6, "300");
        sold(c, variant(c, s.rice()), UnitFixtures.seeded(c, s.tenant(), "kg"), 1, "44");
        step.run(c, s, new Second(base, box));
      } finally {
        String later =
            "(SELECT v.id FROM product_variant v WHERE EXISTS (SELECT 1 FROM product_variant w WHERE"
                + " w.product_id = v.product_id AND w.id < v.id))";
        // No order names one, unless the rule this test is about is broken.
        TestSql.execute(
            c,
            "DELETE FROM order_line WHERE selling_unit_id IN (SELECT id FROM selling_unit WHERE"
                + " variant_id IN "
                + later
                + ")");
        TestSql.execute(c, "DELETE FROM selling_unit WHERE variant_id IN " + later);
        TestSql.execute(c, "DELETE FROM product_variant WHERE id IN " + later);
        TestSql.execute(
            c,
            "ALTER TABLE product_variant ADD CONSTRAINT product_variant_one_per_product UNIQUE"
                + " (product_id)");
      }
    }
  }

  private static int i(long id) {
    return (int) id;
  }

  private static Response send(String method, String path, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .request(method, path);
  }

  private static List<String> prices(Connection c, CaseShop s) throws SQLException {
    return SellingUnitFixtures.of(c, s.ham());
  }

  @Test
  @TestSecurity(
      user = "second-variant",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "second-variant")})
  void everythingAboutAProductWithTwoVariantsIsAnsweredByItsFirstOnesBaseUnit()
      throws SQLException {
    withSecondVariants(
        "second-variant",
        (c, s, second) -> {
          var everyUnit =
              contains(i(s.pack()), i(s.crate()), i(second.base()), i(second.box()));
          given()
              .basePath("")
              .get("/api/products")
              .then()
              .statusCode(200)
              .body("items[0].price", is(120.0f))
              .body("items[0].sellingUnits.id", everyUnit);

          String saved = "{\"name\":\"Ham\",\"unit\":\"pack\",\"price\":125}";
          send("PUT", "/api/products/" + s.ham(), saved)
              .then()
              .statusCode(200)
              .body("price", is(125.0f))
              .body("sellingUnits.price", contains(125.0f, 2400.0f, 55.0f, 300.0f));

          SellingUnitOrderingApiTest.place(s.ben(), of(s.ham(), "2"))
              .then()
              .statusCode(201)
              .body("lines.sellingUnitId", contains(i(s.pack())))
              .body("total", is(250.0f));

          String tierPrice = "/api/products/" + s.ham() + "/tier-prices/" + s.gold();
          send("PUT", tierPrice, "{\"price\":100}")
              .then()
              .statusCode(200)
              .body("products[0].sellingUnitId", is(i(s.pack())))
              .body("products[0].tierPrice", is(100.0f))
              .body("products.findAll { it.productId == " + s.ham() + " }.size()", is(1))
              .body(
                  "products[0].sellingUnits.sellingUnitId",
                  contains(i(s.crate()), i(second.base()), i(second.box())));
          assertEquals(
              List.of(s.pack() + " " + s.gold() + " 100.00"),
              SellingUnitFixtures.tierPrices(c, s.ham()));
          SellingUnitCatalogApiTest.list(s.rosa())
              .body("products[0].price", is(100.0f))
              .body("products[0].sellingUnits.id", everyUnit)
              .body("products[0].sellingUnits.price", contains(100.0f, 2400.0f, 55.0f, 300.0f));
          given().basePath("").delete(tierPrice).then().statusCode(204);
          assertEquals(List.of(), SellingUnitFixtures.tierPrices(c, s.ham()));

          // The Box is the second variant's; the first is not sold by it yet.
          long box =
              ((Number)
                      TestSql.one(
                              c, "SELECT unit_id FROM selling_unit WHERE id = ?", second.box())
                          .get("unit_id"))
                  .longValue();
          add(s.ham(), sellingUnit(box, "12", "1300")).then().statusCode(201);
          assertEquals("Box 12 1300.00 true", prices(c, s).getLast());
          add(s.ham(), sellingUnit(box, "12", "1300")).then().statusCode(422);
        });
  }

  /** Decision 32: no variant of a product is left on another base unit than the rest. */
  @Test
  @TestSecurity(
      user = "second-variant-unit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "second-variant-unit")})
  void aNewBaseUnitIsEveryVariantsAndABiggerUnitOfAnyVariantRefusesIt() throws SQLException {
    withSecondVariants(
        "second-variant-unit",
        (c, s, second) -> {
          send("PUT", "/api/products/" + s.rice(), "{\"name\":\"Rice\",\"unit\":\"pc\",\"price\":61}")
              .then()
              .statusCode(200)
              .body("sellingUnits.unit", contains("pc", "pc"))
              .body("sellingUnits.price", contains(61.0f, 44.0f));
          TestSql.execute(c, "DELETE FROM selling_unit WHERE id = ?", s.crate());
          send("PUT", "/api/products/" + s.ham(), "{\"name\":\"Ham\",\"unit\":\"pc\",\"price\":61}")
              .then()
              .statusCode(409)
              .body(
                  "detail",
                  is("Base unit cannot change while the product has bigger selling units"));
          assertEquals(
              List.of("pack 1 120.00 true", "pack 1 55.00 true", "Box 6 300.00 true"),
              prices(c, s));
        });
  }
}
