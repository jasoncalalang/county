package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * L1 (plan PI6, A14): an entry is inserted and never locked, and its foreign keys take key-share
 * locks, which the application's write lock ({@code for no key update}) does not conflict with. So
 * an entry for a business inserts while a placement holds that business and waits for a product.
 */
@QuarkusTest
class AuditLockApiTest {
  @Inject AgroalDataSource source;

  @Test
  void anEntryInsertsWhileAPlacementHoldsTheBusinessAndWaitsForAProduct() throws Exception {
    AuditSchemaTest.Shop shop;
    String token = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "audit_entry");
      shop = AuditSchemaTest.shop(c);
      TestSql.execute(c, "UPDATE reseller SET token = ? WHERE id = ?", token, shop.reseller());
    }
    var pool = Executors.newSingleThreadExecutor();
    try (Connection holder = source.getConnection();
        Connection writer = source.getConnection()) {
      holder.setAutoCommit(false);
      // An owner's price save in flight: the product row is held as the application holds it.
      TestSql.execute(holder, "UPDATE product SET price = 150 WHERE id = ?", shop.product());
      Future<io.restassured.response.Response> placement =
          pool.submit(
              () ->
                  given()
                      .basePath("")
                      .contentType("application/json")
                      .body(ConcurrentOrderingTest.body(shop.product(), 2, UUID.randomUUID()))
                      .post("/api/order/" + token + "/orders"));
      awaitPlacementHoldsTheBusiness(shop.tenant());

      TestSql.execute(writer, "SET lock_timeout = '3s'");
      Instant started = Instant.now();
      assertEquals(
          1,
          TestSql.execute(
              writer,
              "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action,product_id) VALUES"
                  + " (?,now(),?,'product_updated',?)",
              shop.tenant(),
              shop.owner(),
              shop.product()));
      assertTrue(
          Duration.between(started, Instant.now()).compareTo(Duration.ofSeconds(3)) < 0,
          "the entry waited for a lock");

      holder.commit();
      assertEquals(201, placement.get(30, TimeUnit.SECONDS).statusCode());
    } finally {
      pool.shutdownNow();
    }
  }

  /** Waits until the placement holds the business row and waits for the product. */
  private void awaitPlacementHoldsTheBusiness(long tenant) throws Exception {
    Instant giveUp = Instant.now().plus(Duration.ofSeconds(20));
    try (Connection watcher = source.getConnection()) {
      while (Instant.now().isBefore(giveUp)) {
        long waiting =
            ((Number)
                    TestSql.one(
                            watcher,
                            "SELECT count(*) AS n FROM pg_stat_activity WHERE datname ="
                                + " current_database() AND wait_event_type = 'Lock' AND query"
                                + " ILIKE '%from product %for share%'")
                        .get("n"))
                .longValue();
        if (waiting > 0) return;
        Thread.sleep(20);
      }
    }
    throw new AssertionError("The placement never waited for the product of business " + tenant);
  }
}
