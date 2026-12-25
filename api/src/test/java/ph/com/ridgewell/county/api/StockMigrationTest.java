package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The stock migration over variants that exist before it runs (plan PI11, M0). */
@QuarkusTest
class StockMigrationTest {
  @Inject AgroalDataSource source;

  /** Every variant with its product, its label and the levels it has. */
  private static List<Object> levels(Connection c) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT p.name || ' ' || v.label || ' ' || coalesce(string_agg(l.on_hand::text, ','),"
                + " 'none') || ' ' || p.stock_tracked AS v FROM product_variant v JOIN product p ON"
                + " p.id = v.product_id LEFT JOIN stock_level l ON l.variant_id = v.id AND"
                + " l.tenant_id = v.tenant_id GROUP BY p.name, p.stock_tracked, v.id ORDER BY v.id")
        .stream()
        .map(row -> row.get("v"))
        .toList();
  }

  /** Tocino in two sizes and rice in one, as the release before this one writes them. */
  private static long tocino(Connection c) throws SQLException {
    long tenant = TestOwners.createBusiness(c, "stock-migration");
    long tocino = CatalogFixtures.product(c, tenant, "Tocino", "pack", "120");
    CatalogFixtures.variant(c, tocino, "500 g", "220");
    CatalogFixtures.product(c, tenant, "Rice", "kg", "60");
    return tocino;
  }

  @Test
  void everyVariantThereIsHasOneLevelAtNothingAfterIt() throws Exception {
    try (var scratch = MigrationScratch.before(source, "stock_on_hand")) {
      Connection c = scratch.connection();
      tocino(c);

      scratch.migrate();

      assertEquals(
          List.of("Tocino  0.000 false", "Tocino 500 g 0.000 false", "Rice  0.000 false"),
          levels(c));
    }
  }

  private static MigrationScratch migrated(MigrationScratch scratch) {
    try {
      scratch.migrate();
      return scratch;
    } catch (SQLException | IOException e) {
      throw new AssertionError("the migration failed", e);
    }
  }

  // ADR 0009: the previous release serves while this file runs. A variant it has added but not yet
  // committed is waited for, and one it adds afterwards gets its level from the trigger.
  @Test
  void aVariantThePreviousReleaseIsAddingWhileItRunsHasItsLevel() throws Exception {
    try (var scratch = MigrationScratch.before(source, "stock_on_hand")) {
      Connection c = scratch.connection();
      long tocino = tocino(c);
      scratch.commit();

      BlockedRequest.whileHeld(
          source,
          previous -> {
            scratch.join(previous);
            CatalogFixtures.variant(previous, tocino, "1 kg", "430");
          },
          true,
          () -> migrated(scratch));

      CatalogFixtures.variant(c, tocino, "2 kg", "800");
      assertEquals(
          List.of(
              "Tocino  0.000 false",
              "Tocino 500 g 0.000 false",
              "Rice  0.000 false",
              "Tocino 1 kg 0.000 false",
              "Tocino 2 kg 0.000 false"),
          levels(c));
    }
  }
}
