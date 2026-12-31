package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

/** Payments, their lines and their voids as stored, by the owner of the business. */
final class PaymentFixtures {
  private PaymentFixtures() {}

  static final String PAYMENT =
      "INSERT INTO payment(tenant_id,reseller_id,amount,method,paid_on,actor_user_id,at,"
          + "idempotency_key) SELECT id, ?, ?::numeric, ?, ?::date, owner_user_id, now(), ? FROM"
          + " business WHERE id = ?";

  static final String LINE =
      "INSERT INTO payment_allocation(tenant_id,reseller_id,payment_id,order_id,amount,"
          + "actor_user_id,at) SELECT id, ?, ?, ?, ?::numeric, owner_user_id, now() FROM business"
          + " WHERE id = ?";

  static final String VOID =
      "INSERT INTO payment_void(payment_id,tenant_id,reseller_id,reason,actor_user_id,at) SELECT"
          + " ?, id, ?, ?, owner_user_id, now() FROM business WHERE id = ?";

  /** Cash of a reseller's on this day, for no order yet; its id. */
  static long payment(Connection c, long tenant, long reseller, String amount, String paidOn)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            PAYMENT + " RETURNING id",
            reseller,
            amount,
            "cash",
            paidOn,
            UUID.randomUUID(),
            tenant));
  }

  /** So much of a payment for an order. */
  static void line(
      Connection c, long tenant, long reseller, long payment, long order, String amount)
      throws SQLException {
    TestSql.execute(c, LINE, reseller, payment, order, amount, tenant);
  }

  /** So much of a payment of Rosa's for an order, put there by the use of credit with this key. */
  static void credited(
      Connection c, PaymentShop s, long payment, long order, String amount, UUID key)
      throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO payment_allocation(tenant_id,reseller_id,payment_id,order_id,amount,"
            + "actor_user_id,at,credit_key) VALUES (?,?,?,?,?::numeric,?,now(),?)",
        s.tenant(),
        s.rosa().id(),
        payment,
        order,
        amount,
        s.owner(c),
        key);
  }

  /**
   * What the files of a business read: of Rosa's orders the first is paid, the second in part, the
   * third marked paid with a part paid before, and the placed one paid; of Ben's, the placed one
   * was paid and then cancelled. One payment is voided. Every text is one that no file may hold.
   */
  static void paidInEveryWay(Connection c, PaymentShop s) throws SQLException {
    var rosa = s.rosa();
    long first = secret(c, s, rosa.id(), "2000");
    line(c, s.tenant(), rosa.id(), first, rosa.thousand(), "1000");
    line(c, s.tenant(), rosa.id(), first, rosa.fiveHundred(), "150.50");
    line(c, s.tenant(), rosa.id(), first, rosa.threeHundred(), "100");
    line(c, s.tenant(), rosa.id(), first, rosa.placed(), "200");
    TestSql.execute(
        c, "UPDATE sales_order SET paid = true, paid_at = now() WHERE id = ?", rosa.threeHundred());
    long wrong = secret(c, s, rosa.id(), "300");
    line(c, s.tenant(), rosa.id(), wrong, rosa.fiveHundred(), "300");
    TestSql.execute(c, VOID, wrong, rosa.id(), "Secret reason", s.tenant());
    long bens = secret(c, s, s.ben().id(), "200");
    line(c, s.tenant(), s.ben().id(), bens, s.ben().placed(), "200");
    TestSql.execute(
        c, "UPDATE sales_order SET status = 'cancelled' WHERE id = ?", s.ben().placed());
  }

  private static long secret(Connection c, PaymentShop s, long reseller, String amount)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO payment(tenant_id,reseller_id,amount,method,reference,note,paid_on,"
                + "actor_user_id,at,idempotency_key) VALUES (?,?,?::numeric,'gcash',"
                + "'Secret reference','Secret note',DATE '2026-12-31',?,now(),?) RETURNING id",
            s.tenant(),
            reseller,
            amount,
            s.owner(c),
            UUID.randomUUID()));
  }
}
