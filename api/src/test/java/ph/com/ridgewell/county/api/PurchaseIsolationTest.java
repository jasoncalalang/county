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

/** Suppliers and purchase orders across tenants (plan PI14, I1). */
@QuarkusTest
class PurchaseIsolationTest {
  @Inject AgroalDataSource source;

  /** A business with a supplier of this name and a draft of its Tocino from it. */
  record Buyer(StockShop shop, long supplier, long draft) {}

  private Buyer buyer(String subject, String supplier) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, subject);
      long id = PurchaseFixtures.supplier(c, shop.tenant(), supplier);
      return new Buyer(
          shop, id, PurchaseFixtures.order(c, shop.tenant(), id, shop.small(), "draft"));
    }
  }

  private Buyer another() throws SQLException {
    return buyer("purchase-iso-a-" + UUID.randomUUID(), "Of another");
  }

  @Test
  @TestSecurity(
      user = "purchase-iso-suppliers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-iso-suppliers")})
  void theSuppliersOfAnotherBusinessAreNotListed() throws SQLException {
    buyer("purchase-iso-suppliers", "Acme");
    another();
    PurchaseApi.suppliers().then().statusCode(200).body("name", contains("Acme"));
  }
}
