package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * The minimum is checked against committed state: a placement that waits for a lock reads the
 * tally and the minimum after it gets the lock, so it sees every committed order and every
 * committed edit, and nothing uncommitted. Placements are of the shop's pack at 120.
 */
@QuarkusTest
class MinimumOrderConcurrencyTest {
  private static final String DELIVERY = "2026-12-03";

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinTheClock() {
    clock.pin(manila("2026-12-02T10:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop whose pack has the given minimum. */
  private DiscrepancyFixtures.Shop shop(String subject, int minimum) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, subject);
      TestSql.execute(c, "UPDATE product SET min_order_quantity=? WHERE id=?", minimum, s.ham());
      return s;
    }
  }

  private static Supplier<Response> topUp(DiscrepancyFixtures.Shop s, int quantity) {
    return () ->
        given()
            .basePath("")
            .contentType("application/json")
            .body(ConcurrentOrderingTest.body(s.ham(), quantity, UUID.randomUUID()))
            .post("/api/order/" + s.rosaToken() + "/orders");
  }

  /**
   * Holds the business row and inserts a qualifying order of 5 for Rosa, as another placement of
   * hers would between taking its locks and committing.
   */
  private static BlockedRequest.Held anotherPlacementOfFive(DiscrepancyFixtures.Shop s) {
    return holder -> {
      TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", s.tenant());
      long order =
          TestSql.id(
              TestSql.one(
                  holder,
                  "INSERT INTO sales_order(tenant_id,branch_id,reseller_id,number,placed_at,"
                      + "delivery_date,total,idempotency_key) VALUES (?,"
                      + TestSql.firstBranch(s.tenant())
                      + ",?,1000,now(),?::date,600,?) RETURNING id",
                  s.tenant(),
                  s.rosa(),
                  DELIVERY,
                  UUID.randomUUID()));
      CatalogFixtures.orderLine(
          holder,
          s.tenant(),
          order,
          new CatalogFixtures.Item(s.ham(), "Hamonado", "pack"),
          "5",
          "120.00",
          "600.00");
    };
  }

  @Test
  void aTopUpWaitsForAnOrderThatCommitsAndThenCountsIt() throws Exception {
    // The 201 passes before the gate exists; the rollback test below is the red one.
    var s = shop("minimum-race-commit", 5);

    BlockedRequest.whileHeld(source, anotherPlacementOfFive(s), true, topUp(s, 1))
        .then()
        .statusCode(201)
        .body("deliveryDate", is(DELIVERY));
  }

  @Test
  void aTopUpDoesNotCountAnOrderThatRollsBack() throws Exception {
    var s = shop("minimum-race-rollback", 5);

    BlockedRequest.whileHeld(source, anotherPlacementOfFive(s), false, topUp(s, 1))
        .then()
        .statusCode(422)
        .body(
            "errors.'lines[0].quantity'",
            is(
                "Hamonado has a minimum of 5 pack per delivery date; this order brings you to"
                    + " 1 pack for "
                    + DELIVERY));
    try (Connection c = source.getConnection()) {
      assertEquals(
          0L,
          TestSql.one(
                  c, "SELECT count(*) AS n FROM sales_order WHERE tenant_id=?", s.tenant())
              .get("n"));
    }
  }

  @Test
  void aPlacementThatWaitsForAMinimumBeingRaisedIsHeldToTheNewMinimum() throws Exception {
    var s = shop("minimum-race-edit", 0);
    BlockedRequest.Held raise =
        holder ->
            TestSql.execute(
                holder, "UPDATE product SET min_order_quantity=5 WHERE id=?", s.ham());

    BlockedRequest.whileHeld(source, raise, true, topUp(s, 4))
        .then()
        .statusCode(422)
        .body(
            "errors.'lines[0].quantity'",
            is(
                "Hamonado has a minimum of 5 pack per delivery date; this order brings you to"
                    + " 4 pack for "
                    + DELIVERY));
    topUp(s, 5).get().then().statusCode(201).body("number", is(1));
  }
}
