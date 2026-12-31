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
}
