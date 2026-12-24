package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;
import static ph.com.ridgewell.county.api.CatalogFixtures.unitId;
import static ph.com.ridgewell.county.api.ImportFixtures.column;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * What an import leaves in the audit log (plan PI8, A26, A27): each created row is recorded as a
 * single create records it, by the importing owner, and a refused import records nothing.
 */
@QuarkusTest
class ImportAuditApiTest {
  private static final Instant AT = manila("2026-12-24T09:30:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  @Test
  @TestSecurity(
      user = "import-audit-products",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-audit-products")})
  void eachImportedProductIsRecordedWithItsFiveValuesByTheOwnerWhateverTheBodyNames()
      throws SQLException {
    long tenant = business("import-audit-products");
    long other = business("import-audit-products-other-" + UUID.randomUUID());
    String named =
        ",\"actorUserId\":1,\"at\":\"2020-01-01T00:00:00Z\",\"tenantId\":" + other;
    clock.pin(AT);
    ImportFixtures.postProducts(
            "{\"idempotencyKey\":\""
                + UUID.randomUUID()
                + "\""
                + named
                + ",\"rows\":[{\"name\":\" Hamonado \"," + inUnit("pack") + ",\"price\":120"
                + named
                + "},{\"name\":\"Longganisa\"," + inUnit("kg") + ",\"price\":95.5,\"active\":false,"
                + "\"minOrderQuantity\":1.5},{\"name\":\"Embutido\"," + inUnit("pc") + ",\"price\":60}]}")
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      var entries = AuditRows.entries(c, tenant);
      assertEquals(
          List.of("product_created", "product_created", "product_created"),
          column(entries, "action"));
      assertEquals(
          column(ImportFixtures.products(c, tenant), "id"), column(entries, "product_id"));
      long owner = AuditRows.owner(c, tenant);
      for (var entry : entries) {
        assertEquals(owner, AuditRows.id(entry, "actor_user_id"));
        assertEquals(AT, AuditRows.instant(entry.get("at")));
      }
      assertEquals(
          List.of(
              "name null -> Hamonado",
              "unit null -> pack",
              "price null -> 120.00",
              "active null -> true",
              "min_order_quantity null -> 0"),
          AuditRows.changes(c, TestSql.id(entries.get(0))));
      assertEquals(
          List.of(
              "name null -> Longganisa",
              "unit null -> kg",
              "price null -> 95.50",
              "active null -> false",
              "min_order_quantity null -> 1.5"),
          AuditRows.changes(c, TestSql.id(entries.get(1))));
      assertEquals(List.of(), AuditRows.entries(c, other));
    }
  }

  @Test
  @TestSecurity(
      user = "import-audit-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-audit-refused")})
  void aProductImportRefusedOnALaterRowRecordsNothingAndTheSameFileMendedRecordsItsRows()
      throws SQLException {
    long tenant = business("import-audit-refused");
    UUID key = UUID.randomUUID();
    String good = ImportFixtures.product("Hamonado", unitId("pack"), "120");
    String later = "{\"name\":\"Embutido\"," + inUnit("pc") + ",\"price\":60,\"minOrderQuantity\":%s}";
    ImportFixtures.postProducts(ImportFixtures.body(key, good, later.formatted("0.5")))
        .then()
        .statusCode(422);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, tenant));
    }
    ImportFixtures.postProducts(ImportFixtures.body(key, good, later.formatted("5")))
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("product_created", "product_created"), AuditRows.actions(c, tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "import-audit-replay",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-audit-replay")})
  void theSameProductImportAgainRecordsNothingMore() throws SQLException {
    long tenant = business("import-audit-replay");
    String file =
        ImportFixtures.body(
            UUID.randomUUID(), ImportFixtures.product("Hamonado", unitId("pack"), "120"));
    ImportFixtures.postProducts(file).then().statusCode(201);
    ImportFixtures.postProducts(file).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("product_created"), AuditRows.actions(c, tenant));
    }
  }

  /** Everything both audit tables hold of a business, as text. */
  private static String auditText(Connection c, long tenant) throws SQLException {
    return TestSql.rows(c, "SELECT e::text AS row FROM audit_entry e WHERE tenant_id = ?", tenant)
        + " "
        + TestSql.rows(c, "SELECT a::text AS row FROM audit_change a WHERE tenant_id = ?", tenant);
  }

  @Test
  @TestSecurity(
      user = "import-audit-resellers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-audit-resellers")})
  void eachImportedResellerIsRecordedByTheOwnerWithNoFieldAndNoNameOrNumberIsInTheLog()
      throws SQLException {
    long tenant = business("import-audit-resellers");
    clock.pin(AT);
    String file =
        ImportFixtures.body(
            UUID.randomUUID(),
            ImportFixtures.reseller("Aling Rosa", "09171234567"),
            "{\"name\":\"Mang Ben\",\"mobile\":\"09175550001\",\"actorUserId\":1,"
                + "\"at\":\"2020-01-01T00:00:00Z\"}");
    ImportFixtures.postResellers(file).then().statusCode(201);
    ImportFixtures.postResellers(file).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      var entries = AuditRows.entries(c, tenant);
      assertEquals(List.of("reseller_created", "reseller_created"), column(entries, "action"));
      assertEquals(
          column(ImportFixtures.resellers(c, tenant), "id"), column(entries, "reseller_id"));
      for (var entry : entries) {
        assertEquals(AuditRows.owner(c, tenant), AuditRows.id(entry, "actor_user_id"));
        assertEquals(AT, AuditRows.instant(entry.get("at")));
        assertEquals(List.of(), AuditRows.changes(c, TestSql.id(entry)));
      }
      String log = auditText(c, tenant);
      for (String personal : List.of("Rosa", "Ben", "9171234567", "9175550001"))
        assertFalse(log.contains(personal), personal + " is in the audit log");
    }
  }

  @Test
  @TestSecurity(
      user = "import-audit-resellers-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-audit-resellers-refused")})
  void aResellerImportRefusedOnALaterRowRecordsNothing() throws SQLException {
    long tenant = business("import-audit-resellers-refused");
    ImportFixtures.postResellers(
            ImportFixtures.body(
                UUID.randomUUID(),
                ImportFixtures.reseller("Aling Rosa", "09171234567"),
                ImportFixtures.reseller("Mang Ben", "12345")))
        .then()
        .statusCode(422);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, tenant));
      assertEquals(List.of(), ImportFixtures.batches(c, tenant));
    }
  }
}
