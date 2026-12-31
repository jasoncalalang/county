package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PaymentApi.line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.ReportFixtures.Line;

/**
 * Plan PI8, T1 and T2: a reseller's statement of account for a period, as JSON the page prints.
 * It lists the reseller's delivered orders and their totals, and records nothing.
 */
@QuarkusTest
class StatementApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static io.restassured.response.Response statement(
      long reseller, String from, String to) {
    return given()
        .basePath("")
        .queryParam("from", from)
        .queryParam("to", to)
        .get("/api/resellers/" + reseller + "/statement");
  }

  @Test
  @TestSecurity(
      user = "statement-rows",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "statement-rows")})
  void theStatementListsTheResellersDeliveredOrdersOfThePeriodWithTheirTotals()
      throws SQLException {
    long rosa;
    long[] ids = new long[3];
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "statement-rows");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "100");
      rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      long ben = ReportFixtures.reseller(c, tenant, "Ben", "+639181234567");
      Instant placed = Instant.parse("2026-11-20T01:00:00Z");
      ids[1] =
          ReportFixtures.order(
              c, tenant, rosa, 2, "delivered", LocalDate.parse("2026-12-05"), placed, true, "",
              new Line(ham, "Hamonado", "pack", "2", "100"));
      ids[2] =
          ReportFixtures.order(
              c, tenant, rosa, 4, "delivered", LocalDate.parse("2026-12-05"), placed, false, "",
              new Line(ham, "Hamonado", "pack", "0.5", "100"));
      ids[0] =
          ReportFixtures.order(
              c, tenant, rosa, 5, "delivered", LocalDate.parse("2026-12-03"), placed, false, "",
              new Line(ham, "Hamonado", "pack", "1", "100"));
      ReportFixtures.order(
          c, tenant, rosa, 6, "placed", LocalDate.parse("2026-12-06"), placed, false, "",
          new Line(ham, "Hamonado", "pack", "1", "100"));
      ReportFixtures.order(
          c, tenant, rosa, 7, "cancelled", LocalDate.parse("2026-12-06"), placed, false, "",
          new Line(ham, "Hamonado", "pack", "1", "100"));
      ReportFixtures.order(
          c, tenant, rosa, 9, "delivered", LocalDate.parse("2026-11-30"), placed, false, "",
          new Line(ham, "Hamonado", "pack", "1", "100"));
      ReportFixtures.order(
          c, tenant, ben, 8, "delivered", LocalDate.parse("2026-12-05"), placed, false, "",
          new Line(ham, "Hamonado", "pack", "1", "100"));
    }
    clock.pin(Instant.parse("2026-12-24T02:00:00Z"));
    statement(rosa, "2026-12-01", "2026-12-31")
        .then()
        .statusCode(200)
        .contentType("application/json")
        .body("resellerId", is((int) rosa))
        .body("resellerName", is("Rosa"))
        .body("resellerMobile", is("+639171234567"))
        .body("from", is("2026-12-01"))
        .body("to", is("2026-12-31"))
        .body("generatedAt", is("2026-12-24T02:00:00Z"))
        .body("orders.id", contains((int) ids[0], (int) ids[1], (int) ids[2]))
        .body("orders.number", contains(5, 2, 4))
        .body("orders.deliveryDate", contains("2026-12-03", "2026-12-05", "2026-12-05"))
        .body("orders.total", contains(100.0f, 200.0f, 50.0f))
        .body("orders.paid", contains(false, true, false))
        .body("delivered", is(350.0f))
        .body("paid", is(200.0f))
        .body("unpaid", is(150.0f))
        .body("size()", is(13));
  }

  @Test
  @TestSecurity(
      user = "statement-edges",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "statement-edges")})
  void anUnknownResellerIsNotFoundAndAPeriodWithNoOrdersIsEmptyWithZeros() throws SQLException {
    long rosa;
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "statement-edges");
      rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
    }
    statement(rosa, "2026-12-01", "2026-12-31")
        .then()
        .statusCode(200)
        .body("orders", hasSize(0))
        .body("delivered", is(0.0f))
        .body("paid", is(0.0f))
        .body("unpaid", is(0.0f));
    statement(Long.MAX_VALUE, "2026-12-01", "2026-12-31")
        .then()
        .statusCode(404)
        .contentType("application/problem+json")
        .body("detail", is("Not found"));
  }

  @Test
  @TestSecurity(
      user = "statement-limit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "statement-limit")})
  void moreOrdersThanAStatementHoldsAreRefusedOnTo() throws SQLException {
    assertEquals(1_000, ph.com.ridgewell.county.domain.ReportRows.MAX_STATEMENT_ORDERS);
    long rosa;
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "statement-limit");
      rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      TestSql.execute(
          c,
          "INSERT INTO sales_order(tenant_id,branch_id,reseller_id,number,placed_at,"
              + "delivery_date,status,total,idempotency_key) SELECT ?, "
              + TestSql.firstBranch(tenant)
              + ", ?, n, now(), DATE '2026-12-10', 'delivered', 20,"
              + " gen_random_uuid() FROM generate_series(1, 1000) n",
          tenant,
          rosa);
      statement(rosa, "2026-12-01", "2026-12-31")
          .then()
          .statusCode(200)
          .body("orders", hasSize(1000))
          .body("delivered", is(20000.0f));
      TestSql.execute(
          c,
          "INSERT INTO sales_order(tenant_id,branch_id,reseller_id,number,placed_at,"
              + "delivery_date,status,total,idempotency_key) VALUES (?,"
              + TestSql.firstBranch(tenant)
              + ",?, 1001, now(), DATE '2026-12-31', 'delivered', 20, gen_random_uuid())",
          tenant,
          rosa);
    }
    statement(rosa, "2026-12-01", "2026-12-31")
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors.to", is("Too many orders for one statement: use a shorter period"))
        .body("errors.size()", is(1));
  }

  // Plan PI15, C-F2: a statement is of the reseller, wherever their orders were.
  @Test
  @TestSecurity(
      user = "statement-branches",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "statement-branches")})
  void aStatementHasTheOrdersOfEveryBranchTheResellerWasAt() throws SQLException {
    long rosa;
    long cebu;
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "statement-branches");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "100");
      rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      Instant placed = Instant.parse("2026-11-20T01:00:00Z");
      Line line = new Line(ham, "Hamonado", "pack", "1", "100");
      ReportFixtures.order(
          c, tenant, rosa, 1, "delivered", LocalDate.parse("2026-12-03"), placed, true, "", line);
      long moved =
          ReportFixtures.order(
              c, tenant, rosa, 2, "delivered", LocalDate.parse("2026-12-05"), placed, false, "",
              line);
      cebu = BranchFixtures.cebu(c, tenant);
      BranchFixtures.move(c, rosa, cebu);
      BranchFixtures.at(c, "sales_order", moved, cebu);
    }
    clock.pin(Instant.parse("2026-12-24T02:00:00Z"));
    statement(rosa, "2026-12-01", "2026-12-31")
        .then()
        .statusCode(200)
        .body("orders.number", contains(1, 2))
        .body("delivered", is(200.0f))
        .body("size()", is(13));
  }

  // Plan PI16, A-S1 and T13
  @Test
  @TestSecurity(
      user = "statement-payments",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "statement-payments")})
  void theStatementSaysWhatIsPaidOfEachOrderAndWhatWasPaidInThePeriod() throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "statement-payments");
    }
    clock.pin(manila(PaymentShop.TODAY + "T15:00:00"));
    var rosa = s.rosa();
    PaymentApi.recorded(
        rosa.id(), "1200", line(rosa.thousand(), "1000"), line(rosa.fiveHundred(), "150.50"));
    PaymentApi.voided(
            PaymentApi.recorded(rosa.id(), "77", line(rosa.fiveHundred(), "77")),
            "\"Typed twice\"")
        .then()
        .statusCode(200);
    paidOn(rosa.id(), "2026-12-01", "60");
    paidOn(rosa.id(), "2026-11-30", "100", line(rosa.threeHundred(), "100"));
    PaymentApi.recorded(s.ben().id(), "5");
    given()
        .basePath("")
        .post("/api/orders/" + rosa.threeHundred() + "/mark-paid")
        .then()
        .statusCode(200);

    statement(rosa.id(), "2026-12-01", "2026-12-31")
        .then()
        .statusCode(200)
        .body("orders.number", contains(1, 2, 3))
        .body("orders.amountPaid", contains(1000.0f, 150.5f, 300.0f))
        .body("orders.amountDue", contains(0.0f, 349.5f, 0.0f))
        .body("orders.paid", contains(true, false, true))
        .body("orders[0].size()", is(7))
        .body("delivered", is(1800.0f))
        .body("paid", is(1450.5f))
        .body("unpaid", is(349.5f))
        .body("payments.paidOn", contains("2026-12-01", "2026-12-31"))
        .body("payments.amount", contains(60.0f, 1200.0f))
        .body("payments.method", contains("cash", "gcash"))
        .body("payments.reference", contains("", "GC-7781"))
        .body("payments[0].size()", is(4))
        .body("owed", is(349.5f))
        .body("credit", is(109.5f));
    // What is owed and left over is of now, whatever the period.
    statement(rosa.id(), "2026-11-01", "2026-11-30")
        .then()
        .statusCode(200)
        .body("orders", hasSize(0))
        .body("payments.amount", contains(100.0f))
        .body("owed", is(349.5f))
        .body("credit", is(109.5f));
  }

  private static void paidOn(long reseller, String day, String amount, String... lines) {
    var cash = PaymentApi.with(PaymentApi.payment(amount, lines), "method", "\"cash\"");
    PaymentApi.record(
            reseller,
            PaymentApi.with(
                PaymentApi.with(cash, "reference", "null"), "paidOn", "\"" + day + "\""))
        .then()
        .statusCode(201);
  }

  // Plan PI16, T17
  @Test
  @TestSecurity(
      user = "statement-payment-limit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "statement-payment-limit")})
  void morePaymentsThanAStatementHoldsAreRefusedOnTo() throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "statement-payment-limit");
      TestSql.execute(
          c,
          "INSERT INTO payment(tenant_id,reseller_id,amount,method,paid_on,actor_user_id,at,"
              + "idempotency_key) SELECT ?, ?, 1, 'cash', DATE '2026-12-10', ?, now(),"
              + " gen_random_uuid() FROM generate_series(1, 500)",
          s.tenant(),
          s.rosa().id(),
          s.owner(c));
    }
    statement(s.rosa().id(), "2026-12-01", "2026-12-31")
        .then()
        .statusCode(200)
        .body("payments", hasSize(500))
        .body("credit", is(500.0f));
    try (Connection c = source.getConnection()) {
      PaymentFixtures.payment(c, s.tenant(), s.rosa().id(), "1", "2026-12-31");
    }
    statement(s.rosa().id(), "2026-12-01", "2026-12-31")
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", is(java.util.Map.of(
            "to", "Too many payments for one statement: use a shorter period")));
    statement(s.rosa().id(), "2026-12-01", "2026-12-30").then().statusCode(200);
  }
}
