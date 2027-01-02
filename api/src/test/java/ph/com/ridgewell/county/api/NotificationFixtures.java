package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

/** The notifications of a business as stored, and a quote its reseller can answer (plan PI19). */
final class NotificationFixtures {
  private NotificationFixtures() {}

  /**
   * A notification by these columns in turn: the business, its reseller, the kind, the order and the
   * quote. It is of now and names the first branch of the business.
   */
  static final String NOTIFICATION =
      "INSERT INTO notification(tenant_id,branch_id,reseller_id,kind,order_id,quote_id,at)"
          + " SELECT b.id, (SELECT min(id) FROM branch WHERE tenant_id = b.id), ?, ?, ?::bigint,"
          + " ?::bigint, now() FROM business b WHERE b.id = ?";

  /** The notifications of a business, oldest first, with every column. */
  static List<Map<String, Object>> rows(Connection c, long tenant) throws SQLException {
    return TestSql.rows(c, "SELECT * FROM notification WHERE tenant_id = ? ORDER BY id", tenant);
  }

  /** What a stored notification tells, and of what; null for no order or no quote. */
  record Told(String kind, long branch, long reseller, Long order, Long quote, Instant at) {}

  /** What the members of a business were told, oldest first. */
  static List<Told> told(DataSource source, PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return rows(c, s.tenant()).stream()
          .map(
              row ->
                  new Told(
                      (String) row.get("kind"),
                      (Long) row.get("branch_id"),
                      (Long) row.get("reseller_id"),
                      (Long) row.get("order_id"),
                      (Long) row.get("quote_id"),
                      ((Timestamp) row.get("at")).toInstant()))
          .toList();
    }
  }

  /** So many placements of an order of the shop's Rosa, told at this moment; their ids. */
  static List<Long> placements(Connection c, PaymentShop s, int count, Instant at)
      throws SQLException {
    return placements(c, s.rosa(), count, at);
  }

  /** The same of an order of this reseller. */
  static List<Long> placements(Connection c, PaymentShop.Buyer buyer, int count, Instant at)
      throws SQLException {
    return TestSql.rows(
            c,
            "INSERT INTO notification(tenant_id,branch_id,reseller_id,kind,order_id,at)"
                + " SELECT o.tenant_id, o.branch_id, o.reseller_id, 'order_placed', o.id, ?"
                + " FROM sales_order o, generate_series(1, ?) WHERE o.id = ? RETURNING id",
            Timestamp.from(at),
            count,
            buyer.placed())
        .stream()
        .map(TestSql::id)
        .toList();
  }

  /** A member turned email on at this moment. */
  static void wantsEmail(Connection c, long tenant, long user, Instant at) throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO notification_setting(tenant_id,user_id,email,changed_at) VALUES (?,?,true,?)"
            + " ON CONFLICT (tenant_id,user_id) DO UPDATE SET email = true,"
            + " changed_at = excluded.changed_at",
        tenant,
        user,
        Timestamp.from(at));
  }

  /** A quote of 200.00 that was sent to a reseller of the shop and can be answered; its id. */
  static long sentQuote(Connection c, PaymentShop s, long reseller, long number)
      throws SQLException {
    long quote =
        ListFixtures.quote(
            c, s.tenant(), reseller, number, "sent", LocalDate.parse("2027-01-31"));
    TestSql.execute(c, "UPDATE quote SET sent_at = now(), total = 200 WHERE id = ?", quote);
    CatalogFixtures.quoteLine(
        c, s.tenant(), quote, new CatalogFixtures.Item(s.ham(), "Hamonado", "pack"), "2", "100",
        "200");
    return quote;
  }
}
