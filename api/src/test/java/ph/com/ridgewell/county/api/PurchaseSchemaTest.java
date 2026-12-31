package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Suppliers and purchase orders as stored (plan PI14, M1): what the database holds and refuses. */
@QuarkusTest
class PurchaseSchemaTest {
  @Inject AgroalDataSource source;

  @BeforeEach
  void theSchemaHasPurchasing() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "supplier");
      TestSql.requireTable(c, "purchase_order");
      TestSql.requireTable(c, "purchase_order_line");
    }
  }

  private static final String SUPPLIER =
      "INSERT INTO supplier(tenant_id,name,active) VALUES (?,?,?)";

  private static final String ORDER =
      "INSERT INTO purchase_order(tenant_id,branch_id,number,supplier_id,supplier_name,status,"
          + "total,created_by_user_id,created_at,idempotency_key) SELECT id, "
          + TestSql.firstBranch("business.id")
          + ", ?, ?, ?, ?, 0, owner_user_id, now(), ? FROM business WHERE id = ?";

  private static final String LINE =
      "INSERT INTO purchase_order_line(tenant_id,po_id,variant_id,product_name,variant_label,"
          + "unit_id,unit_name,fractional,contains,base_unit_name,quantity,cost,total) VALUES"
          + " (?,?,?,'Tocino','250 g',?,'Sack',false,?,'Pack',?::numeric,?::numeric,0)";

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  /** A shop with a supplier and a unit to buy in. */
  private record Buyer(StockShop shop, long supplier, long sack) {
    long tenant() {
      return shop.tenant();
    }
  }

  private static Buyer buyer(Connection c) throws SQLException {
    var shop = StockShop.make(c, "purchase-schema-" + UUID.randomUUID());
    long supplier =
        TestSql.id(TestSql.one(c, SUPPLIER + " RETURNING id", shop.tenant(), "Acme", true));
    return new Buyer(shop, supplier, UnitFixtures.unit(c, shop.tenant(), "Sack", false));
  }

  private static long draft(Connection c, Buyer b) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c, ORDER + " RETURNING id", 1L, b.supplier(), null, "draft", UUID.randomUUID(),
            b.tenant()));
  }

  @Test
  void oneActiveSupplierHasANameWhateverItsCase() throws SQLException {
    try (Connection c = source.getConnection()) {
      var b = buyer(c);
      refused(c, "unique_active_supplier", SUPPLIER, b.tenant(), "ACME", true);
      assertEquals(1, TestSql.execute(c, SUPPLIER, b.tenant(), "ACME", false));
      assertEquals(1, TestSql.execute(c, SUPPLIER, buyer(c).tenant(), "Acme Two", true));
    }
  }

  @Test
  void aNumberAndAKeyAreUsedOnceInABusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = buyer(c);
      var b = buyer(c);
      var key = UUID.randomUUID();
      assertEquals(
          1, TestSql.execute(c, ORDER, 7L, a.supplier(), null, "draft", key, a.tenant()));
      refused(
          c, "purchase_order_number_unique",
          ORDER, 7L, a.supplier(), null, "draft", UUID.randomUUID(), a.tenant());
      refused(
          c, "purchase_order_key_unique",
          ORDER, 8L, a.supplier(), null, "draft", key, a.tenant());
      assertEquals(
          1, TestSql.execute(c, ORDER, 7L, b.supplier(), null, "draft", key, b.tenant()));
    }
  }

  @Test
  void aPurchaseOrderHasAKnownStatusAndOnceOrderedItsSuppliersName() throws SQLException {
    try (Connection c = source.getConnection()) {
      var b = buyer(c);
      refused(
          c, "purchase_order_status_check",
          ORDER, 1L, b.supplier(), "Acme", "placed", UUID.randomUUID(), b.tenant());
      long number = 1;
      for (String named : new String[] {"ordered", "closed"}) {
        refused(
            c, "purchase_order_supplier_name_check",
            ORDER, number, b.supplier(), null, named, UUID.randomUUID(), b.tenant());
        assertEquals(
            1,
            TestSql.execute(
                c, ORDER, number, b.supplier(), "Acme", named, UUID.randomUUID(), b.tenant()));
        number++;
      }
      for (String unnamed : new String[] {"draft", "cancelled"})
        assertEquals(
            1,
            TestSql.execute(
                c, ORDER, number++, b.supplier(), null, unnamed, UUID.randomUUID(), b.tenant()));
    }
  }

  @Test
  void aLineIsOfOneVariantWithSomeOfItAtNoCostOrMore() throws SQLException {
    try (Connection c = source.getConnection()) {
      var b = buyer(c);
      long t = b.tenant();
      long po = draft(c, b);
      long small = b.shop().small();
      long sack = b.sack();
      refused(c, "purchase_order_line_contains_check", LINE, t, po, small, sack, 0, "1", "1");
      refused(c, "purchase_order_line_contains_check", LINE, t, po, small, sack, 1001, "1", "1");
      refused(c, "purchase_order_line_quantity_check", LINE, t, po, small, sack, 1, "0", "1");
      refused(c, "purchase_order_line_cost_check", LINE, t, po, small, sack, 1, "1", "-0.01");
      assertEquals(1, TestSql.execute(c, LINE, t, po, small, sack, 1000, "9999", "0"));
      refused(
          c, "purchase_order_line_variant_once", LINE, t, po, small, sack, 1, "1", "1");
      assertEquals(
          1, TestSql.execute(c, LINE, t, po, b.shop().large(), sack, 25, "10.5", "1250.50"));
      assertEquals(
          new BigDecimal("262.500"),
          TestSql.one(
                  c,
                  "SELECT base_quantity AS q FROM purchase_order_line WHERE po_id = ? AND"
                      + " variant_id = ?",
                  po,
                  b.shop().large())
              .get("q"));
      assertEquals(
          1, TestSql.one(c, "SELECT revision AS n FROM purchase_order WHERE id = ?", po).get("n"));
    }
  }

  @Test
  void aPurchaseOrderAndItsLinesAreOfOneBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = buyer(c);
      var b = buyer(c);
      refused(
          c, "purchase_order_tenant_id_supplier_id_fkey",
          ORDER, 1L, b.supplier(), null, "draft", UUID.randomUUID(), a.tenant());
      long po = draft(c, a);
      long small = a.shop().small();
      refused(
          c, "purchase_order_line_tenant_id_variant_id_fkey",
          LINE, a.tenant(), po, b.shop().small(), a.sack(), 1, "1", "1");
      refused(
          c, "purchase_order_line_tenant_id_unit_id_fkey",
          LINE, a.tenant(), po, small, b.sack(), 1, "1", "1");
      refused(
          c, "purchase_order_line_tenant_id_po_id_fkey",
          LINE, b.tenant(), po, b.shop().small(), b.sack(), 1, "1", "1");
      assertEquals(1, TestSql.execute(c, LINE, a.tenant(), po, small, a.sack(), 1, "1", "1"));
    }
  }
}
