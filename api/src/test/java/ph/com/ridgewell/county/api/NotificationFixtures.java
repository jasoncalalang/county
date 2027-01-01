package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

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
