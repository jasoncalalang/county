package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import ph.com.ridgewell.county.api.ReportFixtures.Line;

/**
 * Rows as the releases before units wrote them: a business without units, a product with a unit
 * code and a price, and a line that names only its product. What a migration test puts in a schema
 * of an older version; everything else writes through {@link CatalogFixtures}.
 */
final class PreviousReleaseFixtures {
  private PreviousReleaseFixtures() {}

  static long business(Connection c, String subject) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO business(owner_user_id,name,cutoff,delivery_days) VALUES (?, 'Fixture"
                + " business', '16:00', ARRAY[1,2,3,4,5,6,7]) RETURNING id",
            TestOwners.createUser(c, subject)));
  }

  static long product(Connection c, long tenant, String name, String unit, String price)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO product(tenant_id,name,unit,price) VALUES (?,?,?,?::numeric) RETURNING id",
            tenant,
            name,
            unit,
            price));
  }

  /** A delivered order with its lines in the order given. */
  static long order(Connection c, long tenant, long reseller, long number, Line... lines)
      throws SQLException {
    long id =
        ReportFixtures.order(
            c,
            tenant,
            reseller,
            number,
            "delivered",
            LocalDate.of(2026, 12, 1),
            Instant.parse("2026-11-30T01:00:00Z"),
            false,
            "");
    for (Line line : lines)
      TestSql.execute(
          c,
          "INSERT INTO order_line(tenant_id,order_id,product_id,product_name,unit,quantity,price,"
              + "total) VALUES (?,?,?,?,?,?::numeric,?::numeric,?)",
          tenant,
          id,
          line.product(),
          line.name(),
          line.unit(),
          line.quantity(),
          line.price(),
          line.total());
    TestSql.execute(
        c,
        "UPDATE sales_order SET total = (SELECT coalesce(sum(total),0) FROM order_line WHERE"
            + " order_id = ?) WHERE id = ?",
        id,
        id);
    return id;
  }
}
