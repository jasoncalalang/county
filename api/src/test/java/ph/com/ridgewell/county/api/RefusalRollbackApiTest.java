package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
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
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * A request a service refuses leaves nothing behind. These guard the transaction rollback when the
 * refusal changes from a {@code Problem} to a domain exception: they pass before the change and
 * must pass after it.
 */
@QuarkusTest
class RefusalRollbackApiTest {
  private static final long NO_SUCH_PRODUCT = 987_654_321L;

  @Inject AgroalDataSource source;

  private long count(Connection c, String table, long tenant) throws SQLException {
    return ((Number)
            TestSql.one(c, "SELECT count(*) AS n FROM " + table + " WHERE tenant_id = ?", tenant)
                .get("n"))
        .longValue();
  }

  private long inactiveProduct(Connection c, long tenant) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO product(tenant_id,name,unit,price,active) VALUES"
                + " (?,'Retired','pack',50,false) RETURNING id",
            tenant));
  }

  private static String lines(long first, long second) {
    return "[{\"productId\":"
        + first
        + ",\"quantity\":1},{\"productId\":"
        + second
        + ",\"quantity\":1}]";
  }

  private void assertNoOrderRows(Connection c, DiscrepancyFixtures.Shop s) throws SQLException {
    assertEquals(0, count(c, "sales_order", s.tenant()));
    assertEquals(0, count(c, "order_line", s.tenant()));
    assertEquals(0, count(c, "order_event", s.tenant()));
    assertEquals(
        1L,
        TestSql.one(c, "SELECT next_order_number AS n FROM business WHERE id = ?", s.tenant())
            .get("n"));
  }

  @Test
  void anUnknownProductOnTheSecondLineOfAnOrderLeavesNoRows() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, "rollback-order-unknown");
      given()
          .basePath("")
          .contentType("application/json")
          .body(
              "{\"lines\":"
                  + lines(s.ham(), NO_SUCH_PRODUCT)
                  + ",\"idempotencyKey\":\""
                  + UUID.randomUUID()
                  + "\"}")
          .post("/api/order/" + s.rosaToken() + "/orders")
          .then()
          .statusCode(404)
          .body("detail", is("Not found"));
      assertNoOrderRows(c, s);
    }
  }

  @Test
  void anInactiveProductOnTheSecondLineOfAnOrderLeavesNoRows() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, "rollback-order-inactive");
      long retired = inactiveProduct(c, s.tenant());
      given()
          .basePath("")
          .contentType("application/json")
          .body(
              "{\"lines\":"
                  + lines(s.ham(), retired)
                  + ",\"idempotencyKey\":\""
                  + UUID.randomUUID()
                  + "\"}")
          .post("/api/order/" + s.rosaToken() + "/orders")
          .then()
          .statusCode(422)
          .body("errors.'lines[1].productId'", is("Retired is no longer available"));
      assertNoOrderRows(c, s);
    }
  }

  private void assertNoQuoteRows(Connection c, DiscrepancyFixtures.Shop s) throws SQLException {
    assertEquals(0, count(c, "quote", s.tenant()));
    assertEquals(0, count(c, "quote_line", s.tenant()));
    assertEquals(
        1L,
        TestSql.one(c, "SELECT next_quote_number AS n FROM business WHERE id = ?", s.tenant())
            .get("n"));
  }

  @Test
  @TestSecurity(
      user = "rollback-quote-unknown",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "rollback-quote-unknown")})
  void anUnknownProductOnTheSecondLineOfAQuoteLeavesNoRows() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, "rollback-quote-unknown");
      given()
          .basePath("")
          .contentType("application/json")
          .body(
              "{\"resellerId\":"
                  + s.rosa()
                  + ",\"lines\":"
                  + lines(s.ham(), NO_SUCH_PRODUCT)
                  + ",\"expiresOn\":\"2099-01-01\"}")
          .post("/api/quotes")
          .then()
          .statusCode(404)
          .body("detail", is("Not found"));
      assertNoQuoteRows(c, s);
    }
  }

  @Test
  @TestSecurity(
      user = "rollback-quote-inactive",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "rollback-quote-inactive")})
  void anInactiveProductOnTheSecondLineOfAQuoteLeavesNoRows() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, "rollback-quote-inactive");
      long retired = inactiveProduct(c, s.tenant());
      given()
          .basePath("")
          .contentType("application/json")
          .body(
              "{\"resellerId\":"
                  + s.rosa()
                  + ",\"lines\":"
                  + lines(s.ham(), retired)
                  + ",\"expiresOn\":\"2099-01-01\"}")
          .post("/api/quotes")
          .then()
          .statusCode(422)
          .body("errors.'lines[1].productId'", is("Retired is no longer available"));
      assertNoQuoteRows(c, s);
    }
  }

  /** The refusal comes after the first sign-in has already written a user and an identity. */
  @Test
  @TestSecurity(
      user = "rollback-first-sign-in",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "rollback-first-sign-in")})
  void aRefusedFirstBusinessLeavesNoUserOrIdentity() throws SQLException {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Nena\",\"cutoff\":\"25:00\",\"deliveryDays\":[1]}")
        .post("/api/tenants")
        .then()
        .statusCode(422)
        .body("errors.cutoff", is("Enter a time such as 16:00"));
    try (Connection c = source.getConnection()) {
      assertEquals(
          0L,
          TestSql.one(
                  c,
                  "SELECT count(*) AS n FROM external_identity WHERE subject = ?",
                  "rollback-first-sign-in")
              .get("n"));
    }
  }
}
