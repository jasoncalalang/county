package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.ReportRows;

/**
 * Plan PI8, V3: a file holds at most {@link ReportRows#MAX_ROWS} records after its header. One more
 * is refused on {@code to}, never cut short.
 */
@QuarkusTest
class ExportLimitApiTest {
  @Inject AgroalDataSource source;

  private static io.restassured.response.Response orders() {
    return given()
        .basePath("")
        .accept("text/csv")
        .queryParam("from", "2026-12-01")
        .queryParam("to", "2026-12-31")
        .get("/api/exports/orders");
  }

  @Test
  @TestSecurity(
      user = "export-limit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-limit")})
  void theLastRowAFileHoldsIsServedAndOneMoreIsRefusedOnTo() throws SQLException {
    assertEquals(20_000, ReportRows.MAX_ROWS);
    long tenant;
    long reseller;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "export-limit");
      ReportFixtures.product(c, tenant, "Hamonado", "pack", "10");
      ReportFixtures.product(c, tenant, "Longganisa", "pack", "10");
      reseller = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      // Half as many orders as the limit, each with a line of both products.
      TestSql.execute(
          c,
          "INSERT INTO sales_order(tenant_id,branch_id,reseller_id,number,placed_at,"
              + "delivery_date,status,total,idempotency_key) SELECT ?, "
              + TestSql.firstBranch(tenant)
              + ", ?, n, now(), DATE '2026-12-10', 'placed', 20,"
              + " gen_random_uuid() FROM generate_series(1, ?) n",
          tenant,
          reseller,
          ReportRows.MAX_ROWS / 2);
      TestSql.execute(
          c,
          "INSERT INTO order_line(tenant_id,order_id,product_id,product_name,selling_unit_id,"
              + "unit_name,fractional,base_unit_name,quantity,price,total) SELECT o.tenant_id,"
              + " o.id, p.id, p.name, s.id, 'pack', false, 'pack', 1, 10, 10 FROM"
              + " sales_order o JOIN product p ON p.tenant_id = o.tenant_id JOIN product_variant v"
              + " ON v.product_id = p.id JOIN selling_unit s ON s.variant_id = v.id WHERE"
              + " o.tenant_id = ?",
          tenant);
      // What autovacuum does after so many rows: on the statistics of before them the planner reads
      // every line of the business again for each order.
      TestSql.execute(c, "ANALYZE sales_order, order_line");
    }
    var full = orders();
    full.then().statusCode(200);
    assertEquals(
        ReportRows.MAX_ROWS + 1,
        ReportFixtures.records(ReportFixtures.text(full.asByteArray())).size());

    try (Connection c = source.getConnection()) {
      long product = ReportFixtures.product(c, tenant, "Ube jam", "pack", "10");
      ReportFixtures.order(
          c,
          tenant,
          reseller,
          ReportRows.MAX_ROWS,
          "placed",
          java.time.LocalDate.parse("2026-12-31"),
          java.time.Instant.parse("2026-12-01T00:00:00Z"),
          false,
          "",
          new ReportFixtures.Line(product, "Ube jam", "pack", "1", "10"));
    }
    var refused = orders();
    refused
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors.to", is("Too many rows for one file: use a shorter period"))
        .body("errors.size()", is(1));
    assertFalse(refused.asString().contains("Hamonado"));
    assertFalse(refused.asString().contains("\"Order\""));
  }
}
