package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.unitId;
import static ph.com.ridgewell.county.api.ImportFixtures.body;
import static ph.com.ridgewell.county.api.ImportFixtures.column;
import static ph.com.ridgewell.county.api.ImportFixtures.postProducts;
import static ph.com.ridgewell.county.api.ImportFixtures.product;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * An import takes the business row before it looks at anything (plan PI8, C1): two of one business
 * run one after the other, so a key is spent once, and the time is the one after the wait.
 */
@QuarkusTest
class ImportConcurrencyTest {
  private static final String BUSINESS = "SELECT id FROM business WHERE id = ? FOR UPDATE";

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
      user = "import-twice",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-twice")})
  void twoImportsWithOneKeyAtOnceCreateTheRowsOnce() throws Exception {
    long tenant = business("import-twice");
    String file =
        body(UUID.randomUUID(), product("Hamonado", unitId("pack"), "120"), product("Embutido", unitId("pc"), "6"));
    Supplier<Response> request = () -> postProducts(file);

    var responses =
        BlockedRequest.whileHeldByAll(
            source,
            holder -> TestSql.rows(holder, BUSINESS, tenant),
            true,
            List.of(request, request));

    assertEquals(List.of(200, 201), responses.stream().map(Response::statusCode).sorted().toList());
    for (var response : responses) assertEquals(2, response.jsonPath().getInt("created"));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("Hamonado", "Embutido"), column(ImportFixtures.products(c, tenant), "name"));
      assertEquals(1, ImportFixtures.batches(c, tenant).size());
      assertEquals(2, AuditRows.entries(c, tenant).size());
    }
  }

  @Test
  @TestSecurity(
      user = "import-waited",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-waited")})
  void anImportThatWaitedHasTheOneTimeAfterTheWaitInEveryEntryAndItsOwnRow() throws Exception {
    long tenant = business("import-waited");
    Instant after = manila("2026-12-24T09:05:00");
    var response =
        BlockedRequest.whileLocked(
            source,
            clock,
            BUSINESS,
            tenant,
            manila("2026-12-24T09:00:00"),
            after,
            () ->
                postProducts(
                    body(
                        UUID.randomUUID(),
                        product("Hamonado", unitId("pack"), "120"),
                        product("Embutido", unitId("pc"), "6"))));
    assertEquals(201, response.statusCode());
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(after, after),
          AuditRows.entries(c, tenant).stream()
              .map(entry -> AuditRows.instant(entry.get("at")))
              .toList());
      assertEquals(
          List.of(after),
          ImportFixtures.batches(c, tenant).stream()
              .map(batch -> AuditRows.instant(batch.get("created_at")))
              .toList());
    }
  }

  @Test
  @TestSecurity(
      user = "import-number-race",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "import-number-race")})
  void aNumberThatCommitsWhileTheImportWaitsOnItIsAConflictAndNoRowIsKept() throws Exception {
    long tenant = business("import-number-race");
    String file =
        body(
            UUID.randomUUID(),
            ImportFixtures.reseller("Ana", "09175550001"),
            ImportFixtures.reseller("Rosa", "09171234567"),
            ImportFixtures.reseller("Ben", "09175550002"));
    var response =
        BlockedRequest.whileHeld(
            source,
            holder -> ReportFixtures.reseller(holder, tenant, "Rosa first", "+639171234567"),
            true,
            () -> ImportFixtures.postResellers(file));
    assertEquals(409, response.statusCode());
    assertEquals(
        "A record with those details already exists", response.jsonPath().getString("detail"));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("Rosa first"), column(ImportFixtures.resellers(c, tenant), "name"));
      assertEquals(List.of(), ImportFixtures.batches(c, tenant));
      assertEquals(List.of(), AuditRows.entries(c, tenant));
    }
  }
}
