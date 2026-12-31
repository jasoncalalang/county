package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Changes of a business's branches against one another and against what is at them (plan PI15). */
@QuarkusTest
class BranchConcurrencyTest {
  @Inject AgroalDataSource source;

  /** Holds the business, as whatever changes its branches does. */
  private static BlockedRequest.Held business(long tenant) {
    return holder ->
        TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant);
  }

  // B-K4
  @Test
  @TestSecurity(
      user = "branch-two-adds",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-two-adds")})
  void ofTwoAddsAtNineOpenBranchesOneIsRefused() throws Exception {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "branch-two-adds");
      BranchFixtures.open(c, tenant, List.of("B", "C", "D", "E", "F", "G", "H", "I"));
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            business(tenant),
            true,
            List.of(() -> BranchApi.add("Cebu"), () -> BranchApi.add("Davao")));
    assertEquals(
        List.of(201, 409), answers.stream().map(a -> a.statusCode()).sorted().toList());
    try (Connection c = source.getConnection()) {
      assertEquals(10, BranchFixtures.all(c, tenant).size());
    }
  }
}
