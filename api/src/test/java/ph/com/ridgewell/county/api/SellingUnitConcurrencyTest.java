package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.body;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.by;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.created;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.add;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.sellingUnit;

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

/** Changes to one product's selling units at once (plan PI9, C2 and C3): its lock guards them. */
@QuarkusTest
class SellingUnitConcurrencyTest {
  /** The lock a service takes to write the row; a foreign key's check of it does not wait. */
  private static final String PRODUCT = "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE";

  @Inject AgroalDataSource source;

  /** A business with a product by the pack, {@code more} bigger units of it, and two to add. */
  record Shop(long ham, long crate, long box) {}

  private Shop shop(String subject, int more) throws SQLException {
    long tenant;
    long crate;
    long box;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, subject);
      crate = UnitFixtures.unit(c, tenant, "Case", false);
      box = UnitFixtures.unit(c, tenant, "Box", false);
      long ham = created(body("Hamonado", by(UnitFixtures.seeded(c, tenant, "pack")), "0"));
      for (int i = 0; i < more; i++)
        SellingUnitFixtures.bigger(c, ham, UnitFixtures.unit(c, tenant, "u" + i, false), 6, "700");
      return new Shop(ham, crate, box);
    }
  }

  /** Both requests, let go at once after both were seen waiting for the product. */
  private List<Response> atOnce(long product, Supplier<Response> one, Supplier<Response> other)
      throws Exception {
    return BlockedRequest.whileHeldByAll(
        source, holder -> TestSql.rows(holder, PRODUCT, product), true, List.of(one, other));
  }

  private int sold(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SellingUnitFixtures.of(c, product).size();
    }
  }

  private static List<Integer> statuses(List<Response> responses) {
    return responses.stream().map(Response::statusCode).sorted().toList();
  }

  // C3
  @Test
  @TestSecurity(
      user = "selling-same-unit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-same-unit")})
  void oneUnitAddedTwiceAtOnceIsAddedOnceAndTheOtherIsRefusedOnTheUnit() throws Exception {
    Shop s = shop("selling-same-unit", 0);
    Supplier<Response> crate = () -> add(s.ham(), sellingUnit(s.crate(), "24", "2400"));
    var responses = atOnce(s.ham(), crate, crate);
    assertEquals(List.of(201, 422), statuses(responses));
    var loser = responses.stream().filter(r -> r.statusCode() == 422).findFirst().orElseThrow();
    assertEquals(
        java.util.Map.of("unitId", "This product is already sold by this unit"),
        loser.jsonPath().getMap("errors"));
    assertEquals(2, sold(s.ham()));
  }

  // C3
  @Test
  @TestSecurity(
      user = "selling-last-place",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-last-place")})
  void twoUnitsAddedAtOnceToFourAreOneMoreAndOneConflict() throws Exception {
    Shop s = shop("selling-last-place", 3);
    assertEquals(
        List.of(201, 409),
        statuses(
            atOnce(
                s.ham(),
                () -> add(s.ham(), sellingUnit(s.crate(), "24", "2400")),
                () -> add(s.ham(), sellingUnit(s.box(), "12", "1300")))));
    assertEquals(5, sold(s.ham()));
  }
}
