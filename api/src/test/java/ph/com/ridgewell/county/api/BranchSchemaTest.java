package ph.com.ridgewell.county.api;

import static java.util.stream.Collectors.joining;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Table;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.BranchStructureTest;

/**
 * Branches as stored (plan PI15, A-M1, A-M2, B-M5 and B-M6): what the database writes with one, and
 * what it refuses.
 */
@QuarkusTest
class BranchSchemaTest {
  @Inject AgroalDataSource source;
  @Inject EntityManager entities;

  @BeforeEach
  void theSchemaHasBranches() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "branch");
    }
  }

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static final String BRANCH =
      "INSERT INTO branch(tenant_id,name,cutoff,delivery_days,created_at) VALUES"
          + " (?,?,'14:00',?::int[],now())";

  private static StockShop shop(Connection c) throws SQLException {
    return StockShop.make(c, "branch-schema-" + UUID.randomUUID());
  }

  /** The only branch of a business that has one. */
  private static long only(Connection c, long tenant) throws SQLException {
    return TestSql.id(TestSql.one(c, "SELECT id FROM branch WHERE tenant_id = ?", tenant));
  }

  private static long second(Connection c, long tenant) throws SQLException {
    return TestSql.id(TestSql.one(c, BRANCH + " RETURNING id", tenant, "Cebu", "{6,7}"));
  }

  /** What makes a row of each table that names a branch, with a place for its column and value. */
  private static Map<String, String> inserts(StockShop s) {
    String owner = "(SELECT owner_user_id FROM business WHERE id = " + s.tenant() + ")";
    String key = "'" + UUID.randomUUID() + "'";
    Map<String, String> rows = new LinkedHashMap<>();
    rows.put(
        "reseller",
        "INSERT INTO reseller(tenant_id,name,mobile,token%s) VALUES (" + s.tenant()
            + ",'Ana','+639171234599','" + DiscrepancyFixtures.token() + "'%s)");
    rows.put(
        "sales_order",
        "INSERT INTO sales_order(tenant_id,reseller_id,number,placed_at,delivery_date,status,"
            + "total,idempotency_key%s) VALUES (" + s.tenant() + "," + s.rosa()
            + ",900,now(),current_date,'placed',0," + key + "%s)");
    rows.put(
        "stock_level",
        "INSERT INTO stock_level(tenant_id,variant_id%s) VALUES (" + s.tenant() + ","
            + s.plain() + "%s)");
    rows.put(
        "stock_movement",
        "INSERT INTO stock_movement(tenant_id,variant_id,change,on_hand_after,reason,"
            + "actor_user_id,at%s) VALUES (" + s.tenant() + "," + s.small() + ",5,5,'received',"
            + owner + ",now()%s)");
    rows.put(
        "cutoff_override",
        "INSERT INTO cutoff_override(tenant_id,day_of_week,cutoff%s) VALUES (" + s.tenant()
            + ",5,'11:00'%s)");
    rows.put(
        "delivery_blackout",
        "INSERT INTO delivery_blackout(tenant_id,blackout_date%s) VALUES (" + s.tenant()
            + ",'2027-12-25'%s)");
    rows.put(
        "production_run",
        "INSERT INTO production_run(tenant_id,variant_id,product_name,variant_label,unit_name,"
            + "produced,actor_user_id,at,idempotency_key%s) VALUES (" + s.tenant() + ","
            + s.small() + ",'Tocino','250 g','Pack',5," + owner + ",now()," + key + "%s)");
    rows.put(
        "purchase_order",
        "WITH s AS (INSERT INTO supplier(tenant_id,name) VALUES (" + s.tenant() + ",'"
            + UUID.randomUUID() + "') RETURNING id) INSERT INTO purchase_order(tenant_id,number,"
            + "supplier_id,status,total,created_by_user_id,created_at,idempotency_key%s) SELECT "
            + s.tenant() + ",900,id,'draft',0," + owner + ",now()," + key + "%s FROM s");
    return rows;
  }

  // B-M5
  @Test
  void aRowThatNamesNoBranchIsRefused() throws SQLException {
    try (Connection c = source.getConnection()) {
      var inserts = inserts(shop(c));
      assertEquals(BranchMigrationTest.PER_BRANCH.size(), inserts.size());
      for (var row : inserts.entrySet())
        refused(
            c,
            "null value in column \"branch_id\" of relation \"" + row.getKey() + "\"",
            row.getValue().formatted("", ""));
    }
  }

  /** The branches a variant has a level at, each with what is on hand there. */
  private static List<String> levels(Connection c, long variant) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT branch_id || ' ' || on_hand AS l FROM stock_level WHERE variant_id = ?"
                + " ORDER BY branch_id",
            variant)
        .stream()
        .map(row -> (String) row.get("l"))
        .toList();
  }

  // A-M1, and B-M6: closed ones too
  @Test
  void aBusinessHasABranchFromTheStartAndAVariantALevelAtEveryBranch() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "branch-schema-" + UUID.randomUUID());
      var branch = TestSql.one(c, "SELECT * FROM branch WHERE tenant_id = ?", tenant);
      var business = TestSql.one(c, "SELECT * FROM business WHERE id = ?", tenant);
      assertEquals("Main", branch.get("name"));
      assertEquals(true, branch.get("active"));
      assertEquals(business.get("cutoff"), branch.get("cutoff"));
      assertEquals(
          business.get("delivery_days").toString(), branch.get("delivery_days").toString());
      long cebu = second(c, tenant);
      TestSql.execute(c, "UPDATE branch SET active = false WHERE id = ?", cebu);
      long product = CatalogFixtures.product(c, tenant, "Tocino", "pack", "120");
      assertEquals(
          List.of(branch.get("id") + " 0.000", cebu + " 0.000"),
          levels(c, CatalogFixtures.firstVariant(c, product)));
    }
  }

  // B-M6
  @Test
  void aNewBranchHasALevelAtNothingForEveryVariantOfItsBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      var other = shop(c);
      StockShop.track(c, s.small(), "40");
      long first = only(c, s.tenant());
      long cebu = second(c, s.tenant());
      assertEquals(List.of(first + " 40.000", cebu + " 0.000"), levels(c, s.small()));
      assertEquals(
          TestSql.one(c, "SELECT count(*) AS n FROM product_variant WHERE tenant_id = ?", s.tenant()),
          TestSql.one(c, "SELECT count(*) AS n FROM stock_level WHERE branch_id = ?", cebu));
      assertEquals(1, levels(c, other.small()).size());
    }
  }

  // B-M6: neither would see the other's row without waiting for it.
  @Test
  void aVariantAndABranchAddedAtOnceMissNoLevel() throws Exception {
    long tenant;
    long product;
    try (Connection c = source.getConnection()) {
      tenant = shop(c).tenant();
      product = CatalogFixtures.product(c, tenant, "Ube", "pack", "90");
    }
    long[] added = new long[2];
    long cebu =
        BlockedRequest.whileHeld(
            source,
            holder -> added[0] = CatalogFixtures.variant(holder, product, "500 g", "170"),
            true,
            () -> onItsOwn(c -> second(c, tenant)));
    long large =
        BlockedRequest.whileHeld(
            source,
            holder ->
                added[1] =
                    TestSql.id(
                        TestSql.one(holder, BRANCH + " RETURNING id", tenant, "Davao", "{1}")),
            true,
            () -> onItsOwn(c -> CatalogFixtures.variant(c, product, "1 kg", "330")));
    try (Connection c = source.getConnection()) {
      long first = BranchFixtures.first(c, tenant);
      var everywhere = List.of(first + " 0.000", cebu + " 0.000", added[1] + " 0.000");
      assertEquals(everywhere, levels(c, added[0]));
      assertEquals(everywhere, levels(c, large));
    }
  }

  private interface Insert {
    long into(Connection c) throws SQLException;
  }

  private long onItsOwn(Insert insert) {
    try (Connection c = source.getConnection()) {
      return insert.into(c);
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String calendarOf(Connection c, long branch) throws SQLException {
    return (String)
        TestSql.one(
                c,
                "SELECT cutoff || ' ' || delivery_days::text AS m FROM branch WHERE id = ?",
                branch)
            .get("m");
  }

  // B-M5: a branch's calendar is its own; the business's columns are written for a rollback alone.
  @Test
  void aChangeOfTheBusinessesCalendarReachesNoBranch() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = shop(c).tenant();
      long first = only(c, tenant);
      String before = calendarOf(c, first);
      TestSql.execute(
          c,
          "UPDATE business SET cutoff = '13:00', delivery_days = '{2,4}' WHERE id = ?",
          tenant);
      assertEquals(before, calendarOf(c, first));
    }
  }

  // B-M5
  @Test
  void aVariantHasOneLevelAtABranch() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      String insert = "INSERT INTO stock_level(tenant_id,variant_id,branch_id) VALUES (?,?,?)";
      long cebu = second(c, s.tenant());
      for (long branch : new long[] {BranchFixtures.first(c, s.tenant()), cebu})
        refused(
            c, "stock_level_one_per_variant_and_branch", insert, s.tenant(), s.small(), branch);
      TestSql.execute(c, "DELETE FROM stock_level WHERE branch_id = ?", cebu);
      assertEquals(1, TestSql.execute(c, insert, s.tenant(), s.small(), cebu));
    }
  }

  // A-M2
  @Test
  void noRowIsAtABranchOfAnotherBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long theirs = only(c, shop(c).tenant());
      TestSql.execute(c, "DELETE FROM stock_level WHERE variant_id = ?", s.plain());
      for (var row : inserts(s).entrySet())
        refused(
            c, row.getKey() + "_tenant_id_branch_id_fkey",
            row.getValue().formatted(",branch_id", "," + theirs));
    }
  }

  // A-M2
  @Test
  void aMovementIsAtABranchWhereItsVariantHasALevel() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long cebu = second(c, s.tenant());
      TestSql.execute(c, "DELETE FROM stock_level WHERE branch_id = ?", cebu);
      refused(
          c, "stock_movement_variant_id_branch_id_fkey",
          inserts(s).get("stock_movement").formatted(",branch_id", "," + cebu));
    }
  }

  // A-M2
  @Test
  void aBranchHasANameOfItsOwnAmongTheOpenOnesAndDaysOfTheWeek() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = shop(c).tenant();
      refused(c, "unique_active_branch", BRANCH, tenant, "main", "{1}");
      refused(c, "branch_name_check", BRANCH, tenant, "", "{1}");
      refused(c, "character varying(40)", BRANCH, tenant, "x".repeat(41), "{1}");
      for (String days : List.of("{}", "{8}", "{0,1}"))
        refused(c, "branch_delivery_days_check", BRANCH, tenant, "Cebu", days);
      assertEquals(1, TestSql.execute(c, BRANCH, tenant, "x".repeat(40), "{1,2,3,4,5,6,7}"));
      TestSql.execute(c, "UPDATE branch SET active = false WHERE tenant_id = ?", tenant);
      assertEquals(1, TestSql.execute(c, BRANCH, tenant, "main", "{1}"));
    }
  }

  // A-X1. An entry of the audit log may name a branch and is at none: its column can be null.
  @Test
  void everyTableWithABranchHasAnEntityThatIsListedAsBeingAtOne() throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(
          TestSql.one(
              c,
              "SELECT string_agg(table_name, ',' ORDER BY table_name COLLATE \"C\") FROM"
                  + " information_schema.columns WHERE table_schema = current_schema() AND"
                  + " column_name = 'branch_id' AND is_nullable = 'NO'")
              .get("string_agg"),
          entities.getMetamodel().getEntities().stream()
              .filter(entity -> BranchStructureTest.MAPPED.contains(entity.getName()))
              .map(entity -> entity.getJavaType().getAnnotation(Table.class).name())
              .sorted()
              .collect(joining(",")));
    }
  }
}
