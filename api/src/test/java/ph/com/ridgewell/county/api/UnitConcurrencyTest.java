package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Changes to one business's units at once (plan PI9, C1): each takes the business row first. */
@QuarkusTest
class UnitConcurrencyTest {
  /** The lock a service takes to write the row; a foreign key's check of it does not wait. */
  private static final String BUSINESS = "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE";

  @Inject AgroalDataSource source;

  private long business(String subject, int more) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      for (int i = 0; i < more; i++) UnitFixtures.unit(c, tenant, "u" + i, false);
      return tenant;
    }
  }

  private List<String> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return UnitFixtures.units(c, tenant);
    }
  }

  /** Both requests, let go at once after both were seen waiting for the business. */
  private List<Integer> atOnce(long tenant, Supplier<Response> one, Supplier<Response> other)
      throws Exception {
    return BlockedRequest.whileHeldByAll(
            source, holder -> TestSql.rows(holder, BUSINESS, tenant), true, List.of(one, other))
        .stream()
        .map(Response::statusCode)
        .sorted()
        .toList();
  }

  @Test
  @TestSecurity(
      user = "units-same-name",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-same-name")})
  void twoNewUnitsOfOneNameAtOnceAreOneUnitAndOneConflict() throws Exception {
    long tenant = business("units-same-name", 0);
    assertEquals(
        List.of(201, 409),
        atOnce(
            tenant,
            () -> UnitApiTest.create(UnitApiTest.unit("Tray", false)),
            () -> UnitApiTest.create(UnitApiTest.unit("tray", false))));
    assertEquals(4, stored(tenant).size());
  }

  @Test
  @TestSecurity(
      user = "units-last-place",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-last-place")})
  void twoNewUnitsAtFortyNineAreOneUnitAndOneConflict() throws Exception {
    long tenant = business("units-last-place", 46);
    assertEquals(
        List.of(201, 409),
        atOnce(
            tenant,
            () -> UnitApiTest.create(UnitApiTest.unit("Tray", false)),
            () -> UnitApiTest.create(UnitApiTest.unit("Box", false))));
    assertEquals(50, stored(tenant).size());
  }

  // AU1: the values an entry gives are those the save found, also when two are made at once.
  @Test
  @TestSecurity(
      user = "units-two-saves",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-two-saves")})
  void twoSavesAtOnceEachRecordTheNameTheyFound() throws Exception {
    long tenant = business("units-two-saves", 1);
    long unit;
    try (Connection c = source.getConnection()) {
      unit =
          TestSql.id(TestSql.one(c, "SELECT id FROM unit WHERE tenant_id = ? AND name = 'u0'", tenant));
    }
    assertEquals(
        List.of(200, 200),
        atOnce(
            tenant,
            () -> UnitApiTest.save(unit, UnitApiTest.edit("Tray", true)),
            () -> UnitApiTest.save(unit, UnitApiTest.edit("Box", true))));
    try (Connection c = source.getConnection()) {
      var entries = AuditRows.entries(c, tenant);
      assertEquals(2, entries.size());
      String first = AuditRows.changes(c, TestSql.id(entries.get(0))).getFirst();
      String second = AuditRows.changes(c, TestSql.id(entries.get(1))).getFirst();
      String between = first.substring(first.indexOf("-> ") + 3);
      assertEquals("name u0 -> " + between, first);
      assertEquals(
          "name " + between + " -> " + (between.equals("Tray") ? "Box" : "Tray"), second);
    }
  }
}
