package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
 * A list of products and of what each is sold by takes two statements, and a product may be added
 * between them. The product table is locked here, so the list stops at its read of the products.
 */
@QuarkusTest
class SellingUnitReadsApiTest {
  @Inject AgroalDataSource source;

  private CaseShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return CaseShop.make(c, subject);
    }
  }

  private Response whileAProductIsAdded(CaseShop s, String path) throws Exception {
    return BlockedRequest.whileHeld(
        source,
        holder -> {
          TestSql.execute(holder, "LOCK TABLE product IN ACCESS EXCLUSIVE MODE");
          ReportFixtures.product(holder, s.tenant(), "Adobo", "pack", "90");
        },
        true,
        () -> given().basePath("").get(path));
  }

  @Test
  @TestSecurity(
      user = "selling-reads-tier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-reads-tier")})
  void aTiersListHasAProductAddedWhileItWasRead() throws Exception {
    CaseShop s = shop("selling-reads-tier");
    var response = whileAProductIsAdded(s, "/api/price-tiers/" + s.gold() + "/prices");
    assertEquals(200, response.statusCode());
    assertEquals(
        List.of("Hamonado", "Rice", "Adobo", "Saffron", "Truffle"),
        response.jsonPath().getList("products.productName"));
  }

  @Test
  void thePriceListHasAProductAddedWhileItWasRead() throws Exception {
    CaseShop s = shop("selling-reads-list");
    var response = whileAProductIsAdded(s, "/api/order/" + s.ben());
    assertEquals(200, response.statusCode());
    assertEquals(
        List.of("Hamonado", "Rice", "Adobo"), response.jsonPath().getList("products.name"));
  }
}
