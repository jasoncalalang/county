package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.BlockedRequest.Held;

/** The payments migration over a business of the release before it, which goes on serving. */
@QuarkusTest
class PaymentMigrationTest {
  @Inject AgroalDataSource source;

  /** What was marked paid, of orders and of their events, as text the database writes. */
  private static List<Object> marks(Connection c) throws SQLException {
    List<Object> marks = new ArrayList<>();
    marks.addAll(TestSql.rows(c, "SELECT id, paid, paid_at FROM sales_order ORDER BY id"));
    marks.addAll(TestSql.rows(c, "SELECT id, order_id, paid, at FROM order_event ORDER BY id"));
    return marks;
  }

  private static void delivered(Connection c, long order) throws SQLException {
    event(c, order, "confirmed", "delivered");
  }

  /** The event of what the owner did to an order, with the mark the order then has. */
  private static void event(Connection c, long order, String from, String to)
      throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO order_event(tenant_id,order_id,at,from_status,to_status,paid,actor_type,"
            + "actor_user_id) SELECT o.tenant_id, o.id, now(), ?, ?, o.paid, 'owner',"
            + " b.owner_user_id FROM sales_order o JOIN business b ON b.id = o.tenant_id WHERE"
            + " o.id = ?",
        from,
        to,
        order);
  }

  private static void mark(Connection c, long order) throws SQLException {
    assertEquals(
        1,
        TestSql.execute(
            c, "UPDATE sales_order SET paid = true, paid_at = now() WHERE id = ?", order));
  }

  // A-M1 (T19): county does not know how, when or how much came for an order that is only marked.
  @Test
  void noPaymentIsMadeUpAndEveryMarkStaysAndTheReleaseBeforeStillMarks() throws Exception {
    try (var scratch = MigrationScratch.before(source, "payments")) {
      Connection c = scratch.connection();
      var s = PaymentShop.make(c, "payment-migration");
      mark(c, s.rosa().thousand());
      delivered(c, s.rosa().thousand());
      delivered(c, s.rosa().fiveHundred());
      var before = marks(c);

      scratch.migrate();

      assertEquals(before, marks(c));
      for (String table : List.of("payment", "payment_allocation", "payment_void"))
        assertEquals(0L, TestSql.one(c, "SELECT count(*) AS n FROM " + table).get("n"), table);
      // As the release before delivers an order as paid, and marks one paid.
      assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE sales_order SET status = 'delivered', delivered_at = now(), paid = true,"
                  + " paid_at = now() WHERE id = ?",
              s.rosa().placed()));
      delivered(c, s.rosa().placed());
      mark(c, s.rosa().fiveHundred());
    }
  }

  /** What a request of the release before does, in its order: up to when V30 comes, and after. */
  private record Serving(String name, Held before, Held after) {}

  private static Serving placement(PaymentShop s, boolean first) {
    UUID key = UUID.randomUUID();
    return new Serving(
        first ? "a first order" : "an order",
        c -> {
          heldRow(c, "reseller", s.rosa().id());
          heldRow(c, "business", s.tenant());
          TestSql.rows(
              c, "SELECT id FROM sales_order WHERE tenant_id = ? AND idempotency_key = ?",
              s.tenant(), key);
        },
        c -> {
          TestSql.execute(
              c,
              "INSERT INTO sales_order(tenant_id,branch_id,reseller_id,number,placed_at,"
                  + "delivery_date,status,total,idempotency_key) SELECT tenant_id, branch_id, id,"
                  + " 99, now(), current_date, 'placed', 100, ? FROM reseller WHERE id = ?",
              key,
              s.rosa().id());
          TestSql.execute(
              c, "UPDATE business SET next_order_number = 100 WHERE id = ?", s.tenant());
          if (first)
            TestSql.execute(
                c,
                "UPDATE reseller SET has_ordered = true, status = 'active' WHERE id = ?",
                s.rosa().id());
        });
  }

  private static Serving confirm(PaymentShop s) {
    return new Serving(
        "a confirm",
        c -> heldRow(c, "sales_order", s.rosa().placed()),
        c -> {
          event(c, s.rosa().placed(), "placed", "confirmed");
          TestSql.execute(
              c, "UPDATE sales_order SET status = 'confirmed' WHERE id = ?", s.rosa().placed());
          TestSql.rows(c, "SELECT name FROM reseller WHERE id = ?", s.rosa().id());
        });
  }

  private static Serving signIn() {
    return new Serving(
        "a first sign-in that makes a business",
        c -> TestOwners.createUser(c, "payment-first-sign-in"),
        c -> {
          long user =
              ((Number)
                      TestSql.one(
                              c,
                              "SELECT user_id AS u FROM external_identity WHERE subject ="
                                  + " 'payment-first-sign-in'")
                          .get("u"))
                  .longValue();
          CatalogFixtures.business(c, user);
          TestSql.rows(c, "SELECT tenant_id FROM staff_member WHERE user_id = ?", user);
        });
  }

  private static void heldRow(Connection c, String table, long id) throws SQLException {
    TestSql.one(c, "SELECT id FROM " + table + " WHERE id = ? FOR NO KEY UPDATE", id);
  }

  private static MigrationScratch migratedBehind(String request, MigrationScratch scratch) {
    try {
      scratch.migrate();
      return scratch;
    } catch (SQLException | IOException e) {
      throw new AssertionError("the migration failed behind " + request, e);
    }
  }

  // A-M3, ADR 0009: a pod of the release before serves while V30 runs.
  @Test
  void aRequestBegunBeforeTheMigrationFinishesWhileItWaits() throws Exception {
    for (int each = 0; each < 4; each++)
      try (var scratch = MigrationScratch.before(source, "payments")) {
        Connection c = scratch.connection();
        var s = PaymentShop.make(c, "payment-serving");
        scratch.commit();
        var request =
            List.of(placement(s, false), placement(s, true), confirm(s), signIn()).get(each);

        BlockedRequest.whileHeld(
            source,
            previous -> {
              scratch.join(previous);
              request.before().work(previous);
            },
            request.after(),
            true,
            () -> migratedBehind(request.name(), scratch));

        TestSql.requireTable(c, "payment");
      }
  }

  // A-M3: the keys of the new tables take reseller in a mode a held row lets pass, so the
  // migration does not wait for a placement that has touched no order yet.
  @Test
  void aPlacementThatHoldsItsResellerLetsTheMigrationByAndThenGoesOn() throws Exception {
    try (var scratch = MigrationScratch.before(source, "payments");
        var previous = source.getConnection()) {
      var s = PaymentShop.make(scratch.connection(), "payment-passed");
      scratch.commit();
      var placement = placement(s, true);
      previous.setAutoCommit(false);
      scratch.join(previous);
      heldRow(previous, "reseller", s.rosa().id());
      heldRow(previous, "business", s.tenant());

      // Both are of this thread: a migration that waited for the placement would wait for ever.
      TestSql.execute(scratch.connection(), "SET LOCAL lock_timeout = '5s'");
      scratch.migrate();

      BlockedRequest.whileHeldBy(
          source,
          scratch.connection(),
          scratch::commit,
          () -> {
            try {
              placement.before().work(previous);
              placement.after().work(previous);
              previous.commit();
              return true;
            } catch (SQLException e) {
              throw new AssertionError("the placement failed", e);
            }
          });
    }
  }

  /** The locks V30 takes, in the order it does: its own statement, and what its keys ask for. */
  private static final Held LIKE_THE_MIGRATION =
      holder -> {
        TestSql.execute(holder, lockStatement());
        TestSql.execute(
            holder, "LOCK TABLE reseller, app_user IN SHARE ROW EXCLUSIVE MODE");
      };

  private static String lockStatement() {
    try {
      var file = Files.readString(Path.of("src/main/resources/db/migration/V30__payments.sql"));
      var lock = Pattern.compile("(?m)^LOCK TABLE [^;]+;").matcher(file);
      assertTrue(lock.find(), "V30 takes no lock of its own");
      return lock.group();
    } catch (IOException e) {
      throw new AssertionError("there is no V30", e);
    }
  }

  private static Response place(PaymentShop s, PaymentShop.Buyer buyer) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"lines\":[{"
                + CatalogFixtures.baseOf(s.ham())
                + ",\"quantity\":1}],\"idempotencyKey\":\""
                + UUID.randomUUID()
                + "\"}")
        .post("/api/order/" + buyer.token() + "/orders");
  }

  // A-M3
  @Test
  @TestSecurity(
      user = "payment-lock-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-lock-new")})
  void anOrderAFirstOrderAndAFirstSignInBegunAfterItWaitAndThenSucceed() throws Exception {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "payment-lock-owner");
      TestSql.execute(
          c, "UPDATE reseller SET has_ordered = true, status = 'active' WHERE id = ?",
          s.rosa().id());
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            LIKE_THE_MIGRATION,
            true,
            List.of(
                () -> place(s, s.rosa()),
                () -> place(s, s.ben()),
                () -> given().basePath("").get("/api/me")));
    assertEquals(List.of(201, 201, 200), answers.stream().map(Response::statusCode).toList());
  }

  // A-M3
  @Test
  @TestSecurity(
      user = "payment-lock-confirm",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-lock-confirm")})
  void aConfirmBegunAfterItWaitsAndThenSucceeds() throws Exception {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "payment-lock-confirm");
    }
    var answer =
        BlockedRequest.whileHeld(
            source,
            LIKE_THE_MIGRATION,
            true,
            () -> given().basePath("").post("/api/orders/" + s.rosa().placed() + "/confirm"));
    answer.then().statusCode(200);
  }

  /** The lines of a scratch schema with the key of a use of credit, by when they were written. */
  private static List<Object> creditKeys(Connection c) throws SQLException {
    return TestSql.rows(c, "SELECT credit_key FROM payment_allocation ORDER BY id").stream()
        .map(row -> row.get("credit_key"))
        .toList();
  }

  private static void appendOnly(Connection c, String table, String sql) throws SQLException {
    var savepoint = c.setSavepoint();
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql), sql);
    assertTrue(refusal.getMessage().contains(table + " is append-only"), refusal.toString());
    c.rollback(savepoint);
  }

  // C-M1: a line is of its payment, or of a use of credit, and one of before is of its payment.
  @Test
  void theLinesOfTheReleaseBeforeAreOfTheirPaymentsAndItStillWritesThem() throws Exception {
    try (var scratch = MigrationScratch.before(source, "payment_credit")) {
      Connection c = scratch.connection();
      var s = PaymentShop.make(c, "payment-credit-migration");
      PaymentFixtures.paidInEveryWay(c, s);
      String all = "SELECT id, payment_id, order_id, amount FROM payment_allocation ORDER BY id";
      var before = TestSql.rows(c, all);
      int voids = TestSql.rows(c, "SELECT * FROM payment_void").size();

      scratch.migrate();

      assertEquals(before, TestSql.rows(c, all));
      assertEquals(java.util.Collections.nCopies(before.size(), null), creditKeys(c));
      assertEquals(voids, TestSql.rows(c, "SELECT * FROM payment_void").size());
      // As the release before records a payment for an order.
      long payment =
          PaymentFixtures.payment(c, s.tenant(), s.ben().id(), "100", PaymentShop.TODAY);
      PaymentFixtures.line(c, s.tenant(), s.ben().id(), payment, s.ben().thousand(), "100");
      assertEquals(java.util.Collections.nCopies(before.size() + 1, null), creditKeys(c));
      appendOnly(c, "payment_allocation", "UPDATE payment_allocation SET credit_key = NULL");
      for (String table : List.of("payment", "payment_allocation", "payment_void")) {
        appendOnly(c, table, "UPDATE " + table + " SET at = now()");
        appendOnly(c, table, "DELETE FROM " + table);
      }
      // One that others refer to names the first of them the statement reaches.
      appendOnly(c, "", "TRUNCATE payment CASCADE");
      appendOnly(c, "payment_allocation", "TRUNCATE payment_allocation");
      appendOnly(c, "payment_void", "TRUNCATE payment_void");
    }
  }
}
