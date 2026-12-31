package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

/** Suppliers and purchase orders as stored, in plain SQL. */
final class PurchaseFixtures {
  private PurchaseFixtures() {}

  /** An active supplier with nothing but a name; its id. */
  static long supplier(Connection c, long tenant, String name) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c, "INSERT INTO supplier(tenant_id,name) VALUES (?,?) RETURNING id", tenant, name));
  }

  /**
   * A purchase order of the supplier, by the owner, in this status and with the next number: 10 of
   * the variant in its product's own unit, at 5 each. Its id.
   */
  static long order(Connection c, long tenant, long supplier, long variant, String status)
      throws SQLException {
    long order = empty(c, tenant, supplier, status);
    long unit =
        TestSql.id(
            TestSql.one(
                c,
                "SELECT p.unit_id AS id FROM product p JOIN product_variant v ON v.product_id ="
                    + " p.id WHERE v.id = ?",
                variant));
    line(c, order, variant, unit, 1, "10");
    return order;
  }

  /** The same with no line yet. */
  static long empty(Connection c, long tenant, long supplier, String status) throws SQLException {
    var at = TestSql.atBranch(c, TestSql.firstBranch("b.id"));
    return TestSql.id(
        TestSql.one(
            c,
            "WITH b AS (UPDATE business SET next_purchase_number = next_purchase_number + 1"
                + " WHERE id = ? RETURNING id, owner_user_id, next_purchase_number - 1 AS"
                + " number) INSERT INTO purchase_order("
                + at.column()
                + "tenant_id,number,supplier_id,"
                + "supplier_name,status,total,created_by_user_id,created_at,idempotency_key)"
                + " SELECT "
                + at.value()
                + " b.id, b.number, s.id, CASE WHEN ? = 'draft' THEN NULL ELSE s.name"
                + " END, ?, 50, b.owner_user_id, now(), ? FROM b, supplier s WHERE s.id = ?"
                + " RETURNING id",
            tenant,
            status,
            status,
            UUID.randomUUID(),
            supplier));
  }

  /** Buys this many of a unit, of so much of the base unit, at 5 each; the id of the line. */
  static long line(
      Connection c, long order, long variant, long unit, int contains, String quantity)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO purchase_order_line(tenant_id,po_id,variant_id,product_name,"
                + "variant_label,unit_id,unit_name,fractional,contains,base_unit_name,quantity,"
                + "cost,total) SELECT v.tenant_id, ?, v.id, p.name, v.label, u.id, u.name,"
                + " u.fractional, ?, b.name, q.n, 5, 5 * q.n FROM product_variant v JOIN product p"
                + " ON p.id = v.product_id JOIN unit b ON b.id = p.unit_id JOIN unit u ON u.id ="
                + " ?, (SELECT ?::numeric AS n) q WHERE v.id = ? RETURNING id",
            order,
            contains,
            unit,
            quantity,
            variant));
  }

  /** Says when a purchase order is expected. */
  static void expect(Connection c, long order, String day) throws SQLException {
    TestSql.execute(c, "UPDATE purchase_order SET expected_on = ?::date WHERE id = ?", day, order);
  }

  /** Receives this much of a line, in no lot and with no movement to show for it; the receipt's id. */
  static long receipt(Connection c, long line, long actor, String quantity) throws SQLException {
    long receipt =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO purchase_receipt(tenant_id,po_id,reference,actor_user_id,at,"
                    + "idempotency_key) SELECT tenant_id, po_id, 'DR 1042', ?,"
                    + " '2027-01-05T02:00:00Z', ? FROM purchase_order_line WHERE id = ? RETURNING"
                    + " id",
                actor,
                UUID.randomUUID(),
                line));
    TestSql.execute(
        c,
        "INSERT INTO purchase_receipt_line(tenant_id,receipt_id,po_line_id,base_quantity) SELECT"
            + " tenant_id, ?, id, ?::numeric FROM purchase_order_line WHERE id = ?",
        receipt,
        quantity,
        line);
    return receipt;
  }

  /** The only line of a purchase order; its id. */
  static long lineOf(Connection c, long order) throws SQLException {
    return TestSql.id(
        TestSql.one(c, "SELECT id FROM purchase_order_line WHERE po_id = ?", order));
  }
}
