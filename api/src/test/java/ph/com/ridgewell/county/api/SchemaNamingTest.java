package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ADR 0016: what a reseller orders of the business is a sales order, and what the business orders
 * of a supplier is a purchase order. Nothing of the first is still named as the second.
 */
@QuarkusTest
class SchemaNamingTest {
  @Inject AgroalDataSource source;

  /** Whose orders a table holds: which of the two it refers to. */
  private static List<Object> parties(Connection c, String table) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT column_name AS name FROM information_schema.columns WHERE table_schema ="
                + " current_schema() AND table_name = ? AND column_name IN"
                + " ('reseller_id','supplier_id')",
            table)
        .stream()
        .map(row -> row.get("name"))
        .toList();
  }

  @Test
  void aResellersOrdersAreSalesOrdersAndASuppliersArePurchaseOrders() throws Exception {
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("reseller_id"), parties(c, "sales_order"));
      assertEquals(List.of("supplier_id"), parties(c, "purchase_order"));
    }
  }

  @Test
  void nothingOfASalesOrderKeepsTheOldName() throws Exception {
    try (Connection c = source.getConnection()) {
      List<Object> names =
          TestSql.rows(
                  c,
                  "SELECT conname AS name FROM pg_constraint WHERE conrelid = 'sales_order'::regclass"
                      + " UNION ALL SELECT i.relname FROM pg_index x JOIN pg_class i ON i.oid ="
                      + " x.indexrelid WHERE x.indrelid = 'sales_order'::regclass"
                      + " UNION ALL SELECT s.relname FROM pg_depend d JOIN pg_class s ON s.oid ="
                      + " d.objid AND s.relkind = 'S' WHERE d.refobjid = 'sales_order'::regclass")
              .stream()
              .map(row -> row.get("name"))
              .toList();
      assertTrue(names.contains("sales_order_id_seq"), "not all of it was found: " + names);
      assertEquals(
          List.of(),
          names.stream().filter(name -> name.toString().startsWith("purchase_order")).toList());
    }
  }
}
