package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;
import static ph.com.ridgewell.county.api.CatalogFixtures.basePath;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * U2 and U3 (plan PI6, A7, A9): an entry, its changes and the row it records are written by one
 * transaction, and its time is read after the last lock the change took.
 */
@QuarkusTest
class AuditTransactionApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  /**
   * The transaction ids (xmin) of the business's last entry, of its changes, and of the row {@code
   * rowSql} reads, which selects {@code xmin::text AS x}. One transaction wrote them all if the set
   * has one member.
   */
  private Set<String> writers(long tenant, String rowSql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      var entry = AuditRows.last(c, tenant);
      Set<String> writers = new TreeSet<>();
      writers.add(
          (String) TestSql.one(c, "SELECT xmin::text AS x FROM audit_entry WHERE id = ?", TestSql.id(entry)).get("x"));
      for (var change :
          TestSql.rows(c, "SELECT xmin::text AS x FROM audit_change WHERE entry_id = ?", TestSql.id(entry)))
        writers.add((String) change.get("x"));
      writers.add((String) TestSql.one(c, rowSql, args).get("x"));
      return writers;
    }
  }

  private Instant lastAt(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditCatalogApiTest.at(AuditRows.last(c, tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "audit-tx-product",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tx-product")})
  void aProductEntryItsChangesAndTheProductAreWrittenByOneTransaction() throws SQLException {
    var shop = shop("audit-tx-product");
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Hamonado Special\"," + inUnit("pack") + ",\"price\":140}")
        .put("/api/products/" + shop.ham())
        .then()
        .statusCode(200);
    assertEquals(
        1, writers(shop.tenant(), "SELECT xmin::text AS x FROM product WHERE id = ?", shop.ham()).size());
  }

  @Test
  @TestSecurity(
      user = "audit-tx-product-wait",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tx-product-wait")})
  void aProductSaveThatWaitedForTheProductRecordsTheTimeAfterTheWait() throws Exception {
    var shop = shop("audit-tx-product-wait");
    Instant before = manila("2026-12-23T09:00:00");
    Instant after = manila("2026-12-23T09:05:00");
    var response =
        BlockedRequest.whileLocked(
            source,
            clock,
            "SELECT id FROM product WHERE id = ? FOR UPDATE",
            shop.ham(),
            before,
            after,
            () ->
                given()
                    .basePath("")
                    .contentType("application/json")
                    .body("{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"price\":140}")
                    .put("/api/products/" + shop.ham()));
    assertEquals(200, response.statusCode());
    assertEquals(after, lastAt(shop.tenant()));
  }

  @Test
  @TestSecurity(
      user = "audit-tx-tier-price",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tx-tier-price")})
  void aTierPriceEntryItsChangeAndTheTierPriceAreWrittenByOneTransaction() throws SQLException {
    var shop = shop("audit-tx-tier-price");
    long tier;
    try (Connection c = source.getConnection()) {
      tier =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO price_tier(tenant_id,name) VALUES (?,'Gold') RETURNING id",
                  shop.tenant()));
    }
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"price\":100}")
        .put(basePath(shop.ham()) + "/tier-prices/" + tier)
        .then()
        .statusCode(200);
    assertEquals(
        1,
        writers(
                shop.tenant(),
                "SELECT t.xmin::text AS x FROM selling_unit_tier_price t JOIN selling_unit s ON"
                    + " s.id = t.selling_unit_id JOIN product_variant v ON v.id = s.variant_id"
                    + " WHERE v.product_id = ? AND t.price_tier_id = ?",
                shop.ham(),
                tier)
            .size());
  }

  @Test
  @TestSecurity(
      user = "audit-tx-reseller",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tx-reseller")})
  void aResellerEntryItsChangesAndTheResellerAreWrittenByOneTransaction() throws SQLException {
    var shop = shop("audit-tx-reseller");
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Rosa Cruz\",\"mobile\":\"09181234567\"}")
        .put("/api/resellers/" + shop.rosa())
        .then()
        .statusCode(200);
    assertEquals(
        1,
        writers(shop.tenant(), "SELECT xmin::text AS x FROM reseller WHERE id = ?", shop.rosa())
            .size());
  }

  @Test
  @TestSecurity(
      user = "audit-tx-reissue",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tx-reissue")})
  void aReissueAndItsEntryShareOneInstant() throws SQLException {
    var shop = shop("audit-tx-reissue");
    // The clock is not pinned: two reads of it would differ, one read is the same instant.
    for (int i = 0; i < 5; i++) {
      given()
          .basePath("")
          .post("/api/resellers/" + shop.rosa() + "/reissue-link")
          .then()
          .statusCode(200);
      try (Connection c = source.getConnection()) {
        var expires =
            AuditRows.instant(
                TestSql.one(c, "SELECT token_expires_at FROM reseller WHERE id = ?", shop.rosa())
                    .get("token_expires_at"));
        assertEquals(
            ph.com.ridgewell.county.domain.ResellerLink.expiry(lastAt(shop.tenant())), expires);
      }
    }
  }

  @Test
  @TestSecurity(
      user = "audit-tx-business",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tx-business")})
  void aSettingsEntryItsChangesAndTheBusinessAreWrittenByOneTransaction() throws SQLException {
    var shop = shop("audit-tx-business");
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Renamed\",\"cutoff\":\"15:00\",\"deliveryDays\":[1]}")
        .put("/api/settings")
        .then()
        .statusCode(200);
    assertEquals(
        1,
        writers(shop.tenant(), "SELECT xmin::text AS x FROM business WHERE id = ?", shop.tenant())
            .size());
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"start\":\"08:00\",\"end\":\"12:00\",\"restrictedDays\":[7]}")
        .put("/api/settings/order-window")
        .then()
        .statusCode(200);
    assertEquals(
        1,
        writers(shop.tenant(), "SELECT xmin::text AS x FROM business WHERE id = ?", shop.tenant())
            .size());
  }

  @Inject ph.com.ridgewell.county.persistence.Invitations invitations;

  @Test
  @TestSecurity(
      user = "audit-tx-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tx-staff")})
  void anInvitationAndAJoinAreEachWrittenWithTheirEntryByOneTransaction() throws SQLException {
    var shop = shop("audit-tx-staff");
    long invitation =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"email\":\"tx.join@gmail.com\"}")
            .post("/api/staff/invitations")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    assertEquals(
        1,
        writers(shop.tenant(), "SELECT xmin::text AS x FROM staff_invitation WHERE id = ?", invitation)
            .size());
    invitations.accept(
        "audit-tx-staff-joiner",
        new ph.com.ridgewell.county.domain.Requests.TokenEmail("tx.join@gmail.com", Boolean.TRUE, null),
        invitation);
    assertEquals(
        1,
        writers(shop.tenant(), "SELECT xmin::text AS x FROM staff_member WHERE tenant_id = ?", shop.tenant())
            .size());
  }

  @Test
  @TestSecurity(
      user = "audit-tx-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tx-quote")})
  void aQuoteEntryAndTheQuoteAreWrittenByOneTransaction() throws SQLException {
    var shop = shop("audit-tx-quote");
    long quote =
        given()
            .basePath("")
            .contentType("application/json")
            .body(
                "{\"resellerId\":"
                    + shop.rosa()
                    + ",\"lines\":[{"
                    + baseOf(shop.ham())
                    + ",\"quantity\":1}],\"note\":\"\",\"expiresOn\":\"2099-01-01\"}")
            .post("/api/quotes")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    assertEquals(
        1, writers(shop.tenant(), "SELECT xmin::text AS x FROM quote WHERE id = ?", quote).size());
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
    assertEquals(
        1, writers(shop.tenant(), "SELECT xmin::text AS x FROM quote WHERE id = ?", quote).size());
  }
}
