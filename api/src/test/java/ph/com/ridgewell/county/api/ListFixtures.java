package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Resellers, orders and quotes written as stored, with the numbers, statuses and dates a list test
 * chooses, so a test can set the order rows are inserted in apart from the order they are listed
 * in. Each order carries one line named "Line of order N".
 */
final class ListFixtures {
  private ListFixtures() {}

  record Reseller(long id, String token) {}

  private static final AtomicLong MOBILES = new AtomicLong(1_000_000);

  static long product(Connection c, long tenant, String name) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO product(tenant_id,name,unit,price) VALUES (?,?,'pack',10) RETURNING id",
            tenant,
            name));
  }

  static Reseller reseller(Connection c, long tenant, String name) throws SQLException {
    String token = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    long id =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO reseller(tenant_id,name,mobile,token) VALUES (?,?,?,?) RETURNING id",
                tenant,
                name,
                "+63917" + MOBILES.incrementAndGet(),
                token));
    return new Reseller(id, token);
  }

  /** An order of the given number, status and delivery date, with one line of {@code product}. */
  static long order(
      Connection c,
      long tenant,
      long reseller,
      long product,
      long number,
      String status,
      LocalDate delivery)
      throws SQLException {
    return order(c, tenant, reseller, product, number, status, delivery, "20.00");
  }

  /** The same, with the order's total as the stored text of a money amount. */
  static long order(
      Connection c,
      long tenant,
      long reseller,
      long product,
      long number,
      String status,
      LocalDate delivery,
      String total)
      throws SQLException {
    long id =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO sales_order(tenant_id,reseller_id,number,placed_at,delivery_date,"
                    + "status,total,idempotency_key) VALUES (?,?,?,now(),?,?,?::numeric,?)"
                    + " RETURNING id",
                tenant,
                reseller,
                number,
                delivery,
                status,
                total,
                UUID.randomUUID()));
    TestSql.execute(
        c,
        "INSERT INTO order_line(tenant_id,order_id,product_id,product_name,unit,quantity,price,"
            + "total) VALUES (?,?,?,?,'pack',2,10,20)",
        tenant,
        id,
        product,
        "Line of order " + number);
    TestSql.execute(
        c,
        "UPDATE business SET next_order_number = greatest(next_order_number, ?) WHERE id = ?",
        number + 1,
        tenant);
    return id;
  }

  /** A quote of the given number and stored status, valid through {@code expiresOn}. */
  static long quote(
      Connection c,
      long tenant,
      long reseller,
      long number,
      String status,
      LocalDate expiresOn)
      throws SQLException {
    return quote(c, tenant, reseller, number, status, expiresOn, null);
  }

  /** The same, accepted into the order whose id is given (a quote is accepted into one). */
  static long quote(
      Connection c,
      long tenant,
      long reseller,
      long number,
      String status,
      LocalDate expiresOn,
      Long acceptedOrder)
      throws SQLException {
    long id =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
                    + "status,total,accepted_order_id) VALUES (?,?,?,now(),?,?,?,20,?) RETURNING id",
                tenant,
                reseller,
                number,
                expiresOn,
                expiresOn,
                status,
                acceptedOrder));
    TestSql.execute(
        c,
        "UPDATE business SET next_quote_number = greatest(next_quote_number, ?) WHERE id = ?",
        number + 1,
        tenant);
    return id;
  }
}
