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

/** A business's units as stored (plan PI9, M1): their columns, and what the database refuses. */
@QuarkusTest
class UnitSchemaTest {
  @Inject AgroalDataSource source;

  private static long business(Connection c) throws SQLException {
    return TestOwners.createBusiness(c, "unit-schema-" + UUID.randomUUID());
  }

  private static List<String> columns(Connection c, String table, String only) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT column_name || ' ' || data_type || coalesce('(' || character_maximum_length ||"
                + " ')', '') || CASE is_nullable WHEN 'NO' THEN ' not null' ELSE '' END AS col"
                + " FROM information_schema.columns WHERE table_schema = current_schema()"
                + " AND table_name = ? AND column_name ~ ? ORDER BY ordinal_position",
            table,
            only)
        .stream()
        .map(row -> (String) row.get("col"))
        .toList();
  }

  private static void refused(Connection c, String constraint, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(constraint), "refused by another rule: " + refusal);
  }

  @Test
  void aUnitHasANameWhetherItTakesFractionsWhetherItIsActiveAndACode() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "unit");
      assertEquals(
          List.of(
              "id bigint not null",
              "tenant_id bigint not null",
              "name character varying(20) not null",
              "fractional boolean not null",
              "active boolean not null",
              "code character varying(4)"),
          columns(c, "unit", "."));
      assertEquals(List.of("unit_id bigint not null"), columns(c, "product", "^unit_id$"));
      assertEquals(List.of("unit_id bigint"), columns(c, "audit_entry", "^unit_id$"));
    }
  }

  @Test
  void theThreeLineTablesCaptureTheNameAndWhetherItTakesFractions() throws SQLException {
    try (Connection c = source.getConnection()) {
      for (String table : List.of("order_line", "quote_line", "discrepancy_line"))
        assertEquals(
            List.of("unit_name character varying(20) not null", "fractional boolean not null"),
            columns(c, table, "^(unit_name|fractional)$"),
            table);
    }
  }

  @Test
  void aNameIsAtMostTwentyCharactersAndTrimmedAndACodeIsOneOfThree() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "unit");
      long tenant = business(c);
      String insert = "INSERT INTO unit(tenant_id,name,fractional) VALUES (?,?,false)";
      assertEquals(1, TestSql.execute(c, insert, tenant, "x".repeat(20)));
      refused(c, "character varying(20)", insert, tenant, "x".repeat(21));
      for (String name : List.of("", " ", " Tray", "Tray "))
        refused(c, "unit_name_check", insert, tenant, name);
      refused(
          c,
          "unit_code_check",
          "INSERT INTO unit(tenant_id,name,fractional,code) VALUES (?,'Box',false,'box')",
          tenant);
    }
  }

  @Test
  void aBusinessHasOneUnitOfEachCodeAndOneActiveUnitOfEachNameInAnyCase() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "unit");
      long tenant = business(c);
      assertEquals(UnitFixtures.SEEDED, UnitFixtures.units(c, tenant));
      refused(
          c,
          "unit_tenant_code_unique",
          "INSERT INTO unit(tenant_id,name,fractional,code) VALUES (?,'Kilo',true,'kg')",
          tenant);
      String insert = "INSERT INTO unit(tenant_id,name,fractional,active) VALUES (?,?,false,?)";
      TestSql.execute(c, insert, tenant, "Tray", true);
      refused(c, "unique_active_unit", insert, tenant, "TRAY", true);
      // A retired unit's name is free, and so is another business's.
      assertEquals(1, TestSql.execute(c, insert, tenant, "Tray", false));
      assertEquals(1, TestSql.execute(c, insert, business(c), "Tray", true));
    }
  }

  @Test
  void aProductAndAnAuditEntryPointOnlyAtAUnitOfTheirOwnBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "unit");
      long a = business(c);
      long b = business(c);
      long unitOfA = UnitFixtures.unit(c, a, "Tray", false);
      long productOfB = ReportFixtures.product(c, b, "Hamonado", "pack", "120");
      refused(
          c,
          "product_tenant_id_unit_id_fkey",
          "UPDATE product SET unit_id = ? WHERE id = ?",
          unitOfA,
          productOfB);
      long productOfA = ReportFixtures.product(c, a, "Hamonado", "pack", "120");
      assertEquals(
          1,
          TestSql.execute(c, "UPDATE product SET unit_id = ? WHERE id = ?", unitOfA, productOfA));
      String entry =
          "INSERT INTO audit_entry(tenant_id,at,actor_user_id,action,unit_id) SELECT id, now(),"
              + " owner_user_id, 'unit_updated', ? FROM business WHERE id = ?";
      refused(c, "audit_entry_tenant_id_unit_id_fkey", entry, unitOfA, b);
      assertEquals(1, TestSql.execute(c, entry, unitOfA, a));
    }
  }
}
