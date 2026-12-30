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
    long order =
        TestSql.id(
            TestSql.one(
                c,
                "WITH b AS (UPDATE business SET next_purchase_number = next_purchase_number + 1"
                    + " WHERE id = ? RETURNING id, owner_user_id, next_purchase_number - 1 AS"
                    + " number) INSERT INTO purchase_order(tenant_id,number,supplier_id,"
                    + "supplier_name,status,total,created_by_user_id,created_at,idempotency_key)"
                    + " SELECT b.id, b.number, s.id, CASE WHEN ? = 'draft' THEN NULL ELSE s.name"
                    + " END, ?, 50, b.owner_user_id, now(), ? FROM b, supplier s WHERE s.id = ?"
                    + " RETURNING id",
                tenant,
                status,
                status,
                UUID.randomUUID(),
                supplier));
    TestSql.execute(
        c,
        "INSERT INTO purchase_order_line(tenant_id,po_id,variant_id,product_name,variant_label,"
            + "unit_id,unit_name,fractional,contains,base_unit_name,quantity,cost,total) SELECT"
            + " v.tenant_id, ?, v.id, p.name, v.label, u.id, u.name, u.fractional, 1, u.name, 10,"
            + " 5, 50 FROM product_variant v JOIN product p ON p.id = v.product_id JOIN unit u ON"
            + " u.id = p.unit_id WHERE v.id = ?",
        order,
        variant);
    return order;
  }

  /** The only line of a purchase order; its id. */
  static long lineOf(Connection c, long order) throws SQLException {
    return TestSql.id(
        TestSql.one(c, "SELECT id FROM purchase_order_line WHERE po_id = ?", order));
  }
}
