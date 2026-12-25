package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.StockShop.line;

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
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The stock of one business and the owner and the staff of another (plan PI11, I1). */
@QuarkusTest
class StockIsolationTest {
  @Inject AgroalDataSource source;

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  private StockShop another() throws SQLException {
    return shop("stock-iso-a-" + UUID.randomUUID());
  }

  private static void notFound(Response response) {
    response.then().statusCode(404).body("detail", is("Not found"));
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-read",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-read")})
  void theOwnerOfAnotherBusinessDoesNotReadAProductsStock() throws SQLException {
    var b = shop("stock-iso-read");
    var a = another();
    notFound(StockApi.ofProduct(a.tocino()));
    notFound(StockApi.ofProduct(Long.MAX_VALUE));
    StockApi.ofProduct(b.tocino()).then().statusCode(200);
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-read-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-read-staff")})
  void theStaffOfAnotherBusinessDoNotReadAProductsStock() throws SQLException {
    var b = another();
    var a = another();
    try (Connection c = source.getConnection()) {
      TestOwners.addStaff(c, b.tenant(), "stock-iso-read-staff");
    }
    notFound(StockApi.ofProduct(a.tocino()));
    StockApi.ofProduct(b.tocino()).then().statusCode(200);
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-promised",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-promised")})
  void theOrdersOfAnotherBusinessPromiseNothingOfThisOnes() throws SQLException {
    var b = shop("stock-iso-promised");
    var a = another();
    try (Connection c = source.getConnection()) {
      a.order(c, "placed", line(a.smallPack(), "9"));
      b.order(c, "placed", line(b.smallPack(), "4"));
    }
    assertEquals(
        List.of("250 g 0 4 -4", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(b.tocino())));
  }
}
