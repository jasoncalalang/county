package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** PD9 in the schema: a product's minimum is numeric(7,3), 0 to 9999, and 0 means none. */
@QuarkusTest
class MinimumOrderSchemaTest {
  @Inject AgroalDataSource source;

  private static final String CHECK_VIOLATION = "23514";
  private static final String NUMERIC_OVERFLOW = "22003";

  @Test
  void theMinimumIsNotNullAndDefaultsToNone() throws SQLException {
    try (Connection c = source.getConnection()) {
      var column =
          TestSql.one(
              c,
              "SELECT data_type, numeric_precision, numeric_scale, is_nullable, column_default"
                  + " FROM information_schema.columns WHERE table_schema = current_schema()"
                  + " AND table_name = 'product' AND column_name = 'min_order_quantity'");
      assertEquals("numeric", column.get("data_type"));
      assertEquals(7, column.get("numeric_precision"));
      assertEquals(3, column.get("numeric_scale"));
      assertEquals("NO", column.get("is_nullable"));
      assertEquals("0", column.get("column_default"));
    }
  }

  @Test
  void aProductInsertedWithoutAMinimumHasNone() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "minimum-schema-" + UUID.randomUUID());
      long product =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO product(tenant_id,name,unit_id,unit,price) SELECT tenant_id,"
                      + " 'Rice', id, code, 120 FROM unit WHERE tenant_id = ? AND code = 'kg'"
                      + " RETURNING id",
                  tenant));
      var stored =
          TestSql.one(c, "SELECT min_order_quantity AS minimum FROM product WHERE id=?", product);
      assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) stored.get("minimum")));
    }
  }

  @Test
  void theDatabaseRefusesAMinimumOutsideTheRule() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "minimum-schema-" + UUID.randomUUID());
      // The check refuses what the type can hold; the type itself refuses 10000 (numeric overflow).
      for (String[] refusal :
          new String[][] {
            {"-1", CHECK_VIOLATION},
            {"-0.001", CHECK_VIOLATION},
            {"9999.001", CHECK_VIOLATION},
            {"10000", NUMERIC_OVERFLOW}
          }) {
        String minimum = refusal[0];
        var refused =
            assertThrows(
                SQLException.class,
                () ->
                    CatalogFixtures.product(
                        c, tenant, "Rice " + minimum, "kg", "120", true, minimum),
                minimum);
        assertEquals(refusal[1], refused.getSQLState(), minimum + ": " + refused.getMessage());
      }
      for (String minimum : new String[] {"0", "0.001", "9999"})
        assertTrue(
            CatalogFixtures.product(c, tenant, "Rice " + minimum, "kg", "120", true, minimum) > 0,
            minimum);
    }
  }

  @Test
  void aResellersOrdersForADateHaveAnIndex() throws SQLException {
    try (Connection c = source.getConnection()) {
      var index =
          TestSql.one(
              c,
              "SELECT indexdef AS definition FROM pg_indexes WHERE schemaname = current_schema()"
                  + " AND tablename = 'sales_order'"
                  + " AND indexname = 'sales_order_reseller_delivery_idx'");
      String definition = (String) index.get("definition");
      assertTrue(
          definition.contains("(tenant_id, reseller_id, delivery_date, status)"), definition);
    }
  }
}
