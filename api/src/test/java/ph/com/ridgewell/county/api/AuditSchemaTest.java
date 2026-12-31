package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The audit log's tables (plan PI6, M1 to M4): their columns, append-only, every reference inside
 * the entry's tenant, and no column for personal data.
 */
@QuarkusTest
class AuditSchemaTest {
  @Inject AgroalDataSource source;

  /** A business with one record of each kind an entry refers to, and its owner's user id. */
  record Shop(long tenant, long owner, long product, long tier, long reseller, long quote) {}

  static Shop shop(Connection c) throws SQLException {
    long tenant = TestOwners.createBusiness(c, "audit-schema-" + UUID.randomUUID());
    long owner =
        TestSql.id(TestSql.one(c, "SELECT owner_user_id AS id FROM business WHERE id = ?", tenant));
    long product = CatalogFixtures.product(c, tenant, "Hamonado", "pack", "120");
    long tier =
        TestSql.id(
            TestSql.one(
                c, "INSERT INTO price_tier(tenant_id,name) VALUES (?,'Gold') RETURNING id", tenant));
    long reseller =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
                    + TestSql.firstBranch(tenant)
                    + ",'Rosa','+639171234567',?) RETURNING id",
                tenant,
                UUID.randomUUID().toString().replace("-", "").substring(0, 22)));
    long quote =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
                    + "total) VALUES (?,?,1,now(),current_date,current_date,120) RETURNING id",
                tenant,
                reseller));
    return new Shop(tenant, owner, product, tier, reseller, quote);
  }

  /** An entry of the shop's, by its owner, referring to nothing; its id. */
  static long entry(Connection c, Shop shop) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action) VALUES (?,now(),?,"
                + "'settings_changed') RETURNING id",
            shop.tenant(),
            shop.owner()));
  }

  static long change(Connection c, Shop shop, long entry) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO audit_change(tenant_id,entry_id,field,from_value,to_value) VALUES"
                + " (?,?,'cutoff','16:00','15:00') RETURNING id",
            shop.tenant(),
            entry));
  }

  private static List<String> columns(Connection c, String table) throws SQLException {
    List<String> columns = new ArrayList<>();
    for (Map<String, Object> row :
        TestSql.rows(
            c,
            "SELECT column_name, data_type, character_maximum_length, is_nullable"
                + " FROM information_schema.columns WHERE table_schema = current_schema()"
                + " AND table_name = ? ORDER BY ordinal_position",
            table))
      columns.add(
          row.get("column_name")
              + " "
              + row.get("data_type")
              + (row.get("character_maximum_length") == null
                  ? ""
                  : "(" + row.get("character_maximum_length") + ")")
              + ("NO".equals(row.get("is_nullable")) ? " not null" : ""));
    return columns;
  }

  @Test
  void bothTablesHaveTheirColumnsAndNullability() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(
              "id bigint not null",
              "tenant_id bigint not null",
              "at timestamp with time zone not null",
              "actor_user_id bigint not null",
              "action character varying(40) not null",
              "product_id bigint",
              "price_tier_id bigint",
              "reseller_id bigint",
              "quote_id bigint",
              "staff_user_id bigint",
              "invitation_id bigint",
              "unit_id bigint",
              "selling_unit_id bigint",
              "variant_id bigint",
              "supplier_id bigint",
              "purchase_order_id bigint",
              "branch_id bigint"),
          columns(c, "audit_entry"));
      assertEquals(
          List.of(
              "id bigint not null",
              "tenant_id bigint not null",
              "entry_id bigint not null",
              "field character varying(40) not null",
              "from_value character varying(80)",
              "to_value character varying(80)"),
          columns(c, "audit_change"));
    }
  }

  private static void refusedAsAppendOnly(Connection c, String sql, Object... args) {
    var refused = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args));
    assertTrue(
        refused.getMessage().contains("is append-only"), "refused for another reason: " + refused);
  }

  @Test
  void anEntryAndAChangeCannotBeUpdatedDeletedOrTruncatedAndTheRowsStay() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "audit_entry");
      Shop shop = shop(c);
      long entry = entry(c, shop);
      long change = change(c, shop, entry);

      refusedAsAppendOnly(c, "UPDATE audit_entry SET action = 'quote_sent' WHERE id = ?", entry);
      refusedAsAppendOnly(c, "UPDATE audit_entry SET actor_user_id = actor_user_id WHERE id = ?", entry);
      refusedAsAppendOnly(c, "DELETE FROM audit_entry WHERE id = ?", entry);
      refusedAsAppendOnly(c, "UPDATE audit_change SET to_value = '09:00' WHERE id = ?", change);
      refusedAsAppendOnly(c, "DELETE FROM audit_change WHERE id = ?", change);
      // audit_change refers to audit_entry, so only the two together can be truncated at all.
      refusedAsAppendOnly(c, "TRUNCATE audit_change");
      refusedAsAppendOnly(c, "TRUNCATE audit_entry, audit_change");
      refusedAsAppendOnly(c, "TRUNCATE audit_change, audit_entry");

      var stored = TestSql.one(c, "SELECT action FROM audit_entry WHERE id = ?", entry);
      assertEquals("settings_changed", stored.get("action"));
      var changed = TestSql.one(c, "SELECT to_value FROM audit_change WHERE id = ?", change);
      assertEquals("15:00", changed.get("to_value"));
    }
  }

  private static void refused(Connection c, String sql, Object... args) {
    assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
  }

  @Test
  void anEntryCanReferOnlyToRecordsOfItsOwnBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "audit_entry");
      Shop a = shop(c);
      Shop b = shop(c);
      String insert =
          "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action,%s) VALUES (?,now(),?,"
              + "'product_updated',?)";
      for (var reference :
          List.of(
              Map.entry("product_id", a.product()),
              Map.entry("price_tier_id", a.tier()),
              Map.entry("reseller_id", a.reseller()),
              Map.entry("quote_id", a.quote()))) {
        refused(c, insert.formatted(reference.getKey()), b.tenant(), b.owner(), reference.getValue());
        // The same reference from its own business is stored.
        assertEquals(
            1,
            TestSql.execute(
                c, insert.formatted(reference.getKey()), a.tenant(), a.owner(), reference.getValue()));
      }
      refused(
          c,
          "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action) VALUES (?,now(),?,'quote_sent')",
          a.tenant(),
          Long.MAX_VALUE);
      refused(
          c,
          "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action) VALUES (?,now(),?,'quote_sent')",
          Long.MAX_VALUE,
          a.owner());
      refused(
          c,
          "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action,staff_user_id) VALUES"
              + " (?,now(),?,'staff_removed',?)",
          a.tenant(),
          a.owner(),
          Long.MAX_VALUE);
      long entryOfA = entry(c, a);
      refused(
          c,
          "INSERT INTO audit_change(tenant_id,entry_id,field,to_value) VALUES (?,?,'name','x')",
          b.tenant(),
          entryOfA);
      assertEquals(
          1,
          TestSql.execute(
              c,
              "INSERT INTO audit_change(tenant_id,entry_id,field,to_value) VALUES (?,?,'name','x')",
              a.tenant(),
              entryOfA));
    }
  }

  /** Plan PI14, M4. */
  @Test
  void anEntryCanNameASupplierOrAPurchaseOrderOfItsOwnBusinessOnly() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "supplier");
      Shop a = shop(c);
      Shop b = shop(c);
      long supplier =
          TestSql.id(
              TestSql.one(
                  c, "INSERT INTO supplier(tenant_id,name) VALUES (?,'Acme') RETURNING id", a.tenant()));
      long order =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO purchase_order(tenant_id,branch_id,number,supplier_id,status,total,"
                      + "created_by_user_id,created_at,idempotency_key) VALUES"
                      + " (?,"
                      + TestSql.firstBranch(a.tenant())
                      + ",1,?,'draft',0,?,now(),?) RETURNING id",
                  a.tenant(),
                  supplier,
                  a.owner(),
                  UUID.randomUUID()));
      String insert =
          "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action,%s) VALUES (?,now(),?,"
              + "'supplier_updated',?)";
      for (var reference :
          List.of(Map.entry("supplier_id", supplier), Map.entry("purchase_order_id", order))) {
        String sql = insert.formatted(reference.getKey());
        refused(c, sql, b.tenant(), b.owner(), reference.getValue());
        assertEquals(1, TestSql.execute(c, sql, a.tenant(), a.owner(), reference.getValue()));
      }
    }
  }

  /** Plan PI15, B-M5. */
  @Test
  void anEntryCanNameABranchOfItsOwnBusinessOnly() throws SQLException {
    try (Connection c = source.getConnection()) {
      Shop a = shop(c);
      Shop b = shop(c);
      String insert =
          "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action,branch_id) VALUES"
              + " (?,now(),?,'branch_updated',?)";
      long branch = BranchFixtures.first(c, a.tenant());
      refused(c, insert, b.tenant(), b.owner(), branch);
      assertEquals(
          1,
          assertDoesNotThrow(() -> TestSql.execute(c, insert, a.tenant(), a.owner(), branch)));
    }
  }

  @Test
  void anActionAndAFieldAreLowerCaseWordsAndAFieldIsRecordedOncePerEntry() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "audit_entry");
      Shop a = shop(c);
      refused(
          c,
          "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action) VALUES (?,now(),?,'Quote Sent')",
          a.tenant(),
          a.owner());
      long entry = entry(c, a);
      refused(
          c,
          "INSERT INTO audit_change(tenant_id,entry_id,field,to_value) VALUES (?,?,'Name','x')",
          a.tenant(),
          entry);
      change(c, a, entry);
      refused(
          c,
          "INSERT INTO audit_change(tenant_id,entry_id,field,to_value) VALUES (?,?,'cutoff','x')",
          a.tenant(),
          entry);
    }
  }

  @Test
  void neitherTableHasAColumnForAnAddressANameAMobileOrALink() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          2,
          ((Number)
                  TestSql.one(
                          c,
                          "SELECT count(*) AS n FROM information_schema.tables WHERE table_schema ="
                              + " current_schema() AND table_name IN ('audit_entry','audit_change')")
                      .get("n"))
              .intValue());
      assertEquals(
          List.of(),
          TestSql.rows(
              c,
              "SELECT table_name, column_name FROM information_schema.columns WHERE table_schema ="
                  + " current_schema() AND table_name IN ('audit_entry','audit_change') AND"
                  + " column_name ~ '(email|name|mobile|phone|address|token|link)'"));
    }
  }
}
