package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.StockShop.line;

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

/** What the business reads of its stock (plan PI11, S0 to S3 and C3). */
@QuarkusTest
class StockListApiTest {
  @Inject AgroalDataSource source;

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  // S0
  @Test
  @TestSecurity(
      user = "stock-read-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-read-new")})
  void aProductNobodyTracksHasNothingOnHandInAnyVariant() throws SQLException {
    var s = shop("stock-read-new");
    StockApi.ofProduct(s.tocino())
        .then()
        .statusCode(200)
        .body("productId", is((int) s.tocino()))
        .body("productName", is("Tocino"))
        .body("tracked", is(false))
        .body("unitName", is("Pack"))
        .body("fractional", is(false))
        .body("variants.id", contains((int) s.small(), (int) s.large()))
        .body("variants.productId", everyItem(is((int) s.tocino())))
        .body("variants.productName", everyItem(is("Tocino")))
        .body("variants.variantLabel", contains("250 g", "500 g"))
        .body("variants.unitName", everyItem(is("Pack")))
        .body("variants.active", everyItem(is(true)))
        .body("variants.onHand", everyItem(is(0)))
        .body("variants.committed", everyItem(is(0)))
        .body("variants.available", everyItem(is(0)));
    StockApi.ofProduct(s.longganisa())
        .then()
        .statusCode(200)
        .body("unitName", is("Kilo"))
        .body("fractional", is(true));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.stockTracked", contains(false, false, false));
  }

  // S0
  @Test
  @TestSecurity(
      user = "stock-read-promised",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-read-promised")})
  void whatItsPlacedAndConfirmedOrdersHoldIsPromisedInItsBaseUnit() throws SQLException {
    var s = shop("stock-read-promised");
    try (Connection c = source.getConnection()) {
      s.order(c, "placed", line(s.smallCase(), "1"), line(s.smallPack(), "3"));
      s.order(c, "confirmed", line(s.smallPack(), "2"), line(s.kilo(), "1.25"));
      s.order(c, "delivered", line(s.smallPack(), "100"), line(s.largePack(), "100"));
      s.order(c, "cancelled", line(s.smallCase(), "100"), line(s.kilo(), "100"));
      TestSql.execute(c, "UPDATE stock_level SET on_hand = 40 WHERE variant_id = ?", s.small());
    }
    assertEquals(
        List.of("250 g 40 29 11", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
    assertEquals(
        List.of(" 0 1.25 -1.25"), StockApi.figures(StockApi.ofProduct(s.longganisa())));
  }

  // S0
  @Test
  @TestSecurity(
      user = "stock-read-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-read-retired")})
  void aRetiredVariantIsListedAsNotInUseAndSoIsEveryVariantOfAnInactiveProduct()
      throws SQLException {
    var s = shop("stock-read-retired");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.large());
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", s.puto());
    }
    StockApi.ofProduct(s.tocino()).then().statusCode(200).body("variants.active", contains(true, false));
    StockApi.ofProduct(s.puto()).then().statusCode(200).body("variants.active", contains(false));
  }
}
