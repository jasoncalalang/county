package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductionApi.made;
import static ph.com.ridgewell.county.api.RecipeShop.part;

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

/** A production run beside whatever else moves the same stock, on real locks (plan PI13, B19 to B24). */
@QuarkusTest
class ProductionConcurrencyTest {
  @Inject AgroalDataSource source;

  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var r = RecipeShop.make(c, subject);
      r.tocino(c);
      return r;
    }
  }

  /** Holds a variant's level for writing, as every action that moves it does. */
  private static void hold(Connection c, long variant) throws SQLException {
    TestSql.one(c, "SELECT id FROM stock_level WHERE variant_id = ? FOR NO KEY UPDATE", variant);
  }

  // B24
  @Test
  @TestSecurity(
      user = "production-twice",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-twice")})
  void oneRunSentTwiceAtOnceIsMadeOnce() throws Exception {
    var r = shop("production-twice");
    String body =
        made(r.shop().small(), "48", UUID.randomUUID(), part(r.pork().variant(), "10"));
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, r.shop().small()),
            true,
            List.of(() -> ProductionApi.record(body), () -> ProductionApi.record(body)));
    assertEquals(
        List.of(200, 201), answers.stream().map(Response::statusCode).sorted().toList());
    for (Response answer : answers)
      answer.then().body("id", is((int) answers.getFirst().path("id")));
    try (Connection c = source.getConnection()) {
      assertEquals(1, ProductionApi.runs(c, r.tenant()));
      assertEquals(List.of("produced 48 48"), StockShop.movements(c, r.shop().small()));
      assertEquals(List.of("used -10 -10"), StockShop.movements(c, r.pork().variant()));
    }
  }

  // B24. The key is read under the levels of its own run: used for another at that moment, it is
  // not seen, and its constraint refuses it.
  @Test
  @TestSecurity(
      user = "production-key-two-runs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-key-two-runs")})
  void oneKeySentForTwoVariantsAtOnceIsOfOneRun() throws Exception {
    var r = shop("production-key-two-runs");
    var s = r.shop();
    UUID key = UUID.randomUUID();
    BlockedRequest.whileHeld(
            source,
            c ->
                TestSql.execute(
                    c,
                    "INSERT INTO production_run(tenant_id,variant_id,product_name,variant_label,"
                        + "unit_name,produced,actor_user_id,at,idempotency_key) SELECT id, ?,"
                        + " 'Puto', '', 'Pack', 5, owner_user_id, now(), ? FROM business WHERE id"
                        + " = ?",
                    s.plain(),
                    key,
                    s.tenant()),
            true,
            () -> ProductionApi.record(made(s.small(), "48", key, part(r.pork().variant(), "10"))))
        .then()
        .statusCode(409)
        .body("detail", is("A record with those details already exists"));
    try (Connection c = source.getConnection()) {
      assertEquals(1, ProductionApi.runs(c, r.tenant()));
      assertEquals(List.of(), StockShop.movements(c, r.pork().variant()));
    }
  }
}
