package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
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
import org.junit.jupiter.api.Test;

/** The stock of a variant that joins or returns to a tracked product (plan PI11, V1). */
@QuarkusTest
class StockVariantApiTest {
  @Inject AgroalDataSource source;

  /** A shop with 40 of the 250 g on hand and 9 of the 500 g. */
  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, subject);
      StockShop.track(c, shop.small(), "40");
      StockShop.track(c, shop.large(), "9");
      return shop;
    }
  }

  // V1
  @Test
  @TestSecurity(
      user = "stock-variant-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-variant-new")})
  void aVariantAddedToATrackedProductStartsAtNothingAndIsReceived() throws SQLException {
    var s = shop("stock-variant-new");
    int added =
        VariantApiTest.create(s.tocino(), VariantApiTest.newVariant("1 kg", "400"))
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    assertEquals(
        List.of("250 g 40 0 40", "500 g 9 0 9", "1 kg 0 0 0"), StockApi.page(StockApi.list("")));
    StockApi.adjust(added, "received", "5")
        .then()
        .statusCode(201)
        .body("level.id", is(added))
        .body("level.onHand", is(5));
  }

  // V1
  @Test
  @TestSecurity(
      user = "stock-variant-back",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-variant-back")})
  void aVariantRetiredAndRestoredKeepsWhatIsOnHand() throws SQLException {
    var s = shop("stock-variant-back");
    for (boolean active : new boolean[] {false, true})
      VariantApiTest.save(s.tocino(), s.large(), VariantApiTest.variant("500 g", active))
          .then()
          .statusCode(200);
    assertEquals(List.of("250 g 40 0 40", "500 g 9 0 9"), StockApi.page(StockApi.list("")));
  }
}
