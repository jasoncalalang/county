package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** Suppliers and purchase orders changed two at once (plan PI14, K1 to K4e), on real locks. */
@QuarkusTest
class PurchaseConcurrencyTest {
  /** The locks a service takes to write the row; a foreign key's check of it does not wait. */
  private static final String HOLD_BUSINESS =
      "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE";

  @Inject AgroalDataSource source;

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  // K1
  @Test
  @TestSecurity(
      user = "purchase-lock-name",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "purchase-lock-name")})
  void aSupplierWaitsForTheBusinessAndSeesTheNameThatWasTakenMeanwhile() throws Exception {
    var s = shop("purchase-lock-name");
    BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(holder, HOLD_BUSINESS, s.tenant());
              PurchaseFixtures.supplier(holder, s.tenant(), "ACME");
            },
            true,
            () -> PurchaseApi.createSupplier(PurchaseApi.supplier("Acme")))
        .then()
        .statusCode(409)
        .body("detail", is("An active supplier already has this name"));
    PurchaseApi.suppliers().then().body("name", contains("ACME"));
  }
}
