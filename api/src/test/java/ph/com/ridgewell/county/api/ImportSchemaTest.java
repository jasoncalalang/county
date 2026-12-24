package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * An import's row in the schema (plan PI8, M1): one key once in a business, one of two kinds, 1 to
 * 500 rows, and no column that could hold a name or a number.
 */
@QuarkusTest
class ImportSchemaTest {
  private static final String CHECK_VIOLATION = "23514";
  private static final String UNIQUE_VIOLATION = "23505";

  @Inject AgroalDataSource source;

  private static long business(Connection c) throws SQLException {
    TestSql.requireTable(c, "import_batch");
    return TestOwners.createBusiness(c, "import-schema-" + UUID.randomUUID());
  }

  private static int batch(Connection c, long tenant, String kind, UUID key, int count)
      throws SQLException {
    return TestSql.execute(
        c,
        "INSERT INTO import_batch(tenant_id,kind,idempotency_key,created_count,"
            + "created_by_user_id,created_at) SELECT id, ?, ?, ?, owner_user_id, now()"
            + " FROM business WHERE id = ?",
        kind,
        key,
        count,
        tenant);
  }

  /** The state PostgreSQL refuses the insert with, and the constraint it names. */
  private static void refused(
      String state, String constraint, Connection c, long tenant, String kind, UUID key, int count) {
    var error = assertThrows(SQLException.class, () -> batch(c, tenant, kind, key, count));
    assertEquals(state, error.getSQLState(), error.getMessage());
    assertTrue(error.getMessage().contains(constraint), error.getMessage());
  }

  @Test
  void aBusinessUsesAKeyOnceForEitherKindAndAnotherBusinessMayUseItToo() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      UUID key = UUID.randomUUID();
      assertEquals(1, batch(c, tenant, "products", key, 1));
      String unique = "import_batch_tenant_key_unique";
      refused(UNIQUE_VIOLATION, unique, c, tenant, "products", key, 1);
      refused(UNIQUE_VIOLATION, unique, c, tenant, "resellers", key, 1);
      assertEquals(1, batch(c, tenant, "resellers", UUID.randomUUID(), 1));
      assertEquals(1, batch(c, business(c), "products", key, 1));
    }
  }

  @Test
  void anImportIsOfProductsOrResellersAndOfOneToFiveHundredRows() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      for (String kind : List.of("orders", "Products", ""))
        refused(
            CHECK_VIOLATION, "import_batch_kind_check", c, tenant, kind, UUID.randomUUID(), 1);
      for (int count : new int[] {0, 501, -1})
        refused(
            CHECK_VIOLATION,
            "import_batch_count_check",
            c,
            tenant,
            "products",
            UUID.randomUUID(),
            count);
      assertEquals(1, batch(c, tenant, "products", UUID.randomUUID(), 500));
    }
  }

  @Test
  void everyColumnIsRequiredAndNoneHoldsANameOrANumber() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "import_batch");
      List<String> columns =
          TestSql.rows(
                  c,
                  "SELECT column_name || ' ' || data_type || ' ' || is_nullable AS col FROM"
                      + " information_schema.columns WHERE table_schema = current_schema() AND"
                      + " table_name = 'import_batch' ORDER BY ordinal_position")
              .stream()
              .map(row -> (String) row.get("col"))
              .toList();
      assertEquals(
          List.of(
              "id bigint NO",
              "tenant_id bigint NO",
              "kind character varying NO",
              "idempotency_key uuid NO",
              "created_count integer NO",
              "created_by_user_id bigint NO",
              "created_at timestamp with time zone NO"),
          columns);
    }
  }
}
