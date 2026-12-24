package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.add;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.edit;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.priced;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.sellingUnit;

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
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The units a product is sold by across tenants (plan PI9, I4 and I5). */
@QuarkusTest
class SellingUnitIsolationTest {
  @Inject AgroalDataSource source;

  /** A business with a unit of its own and a product sold by the pack and by that unit. */
  record Shop(long tenant, long crate, long ham, long base, long big, long tier) {}

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long box = UnitFixtures.unit(c, tenant, "Box", false);
      return new Shop(
          tenant,
          UnitFixtures.unit(c, tenant, "Case", false),
          ham,
          SellingUnitFixtures.base(c, ham),
          SellingUnitFixtures.bigger(c, ham, box, 12, "1300"),
          SellingUnitFixtures.tier(c, tenant, "Gold"));
    }
  }

  private Shop another() throws SQLException {
    return shop("selling-iso-a-" + UUID.randomUUID());
  }

  private List<String> stored(Shop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      var stored = new java.util.ArrayList<>(SellingUnitFixtures.of(c, s.ham()));
      stored.addAll(SellingUnitFixtures.tierPrices(c, s.ham()));
      return stored;
    }
  }

  private static void notFound(Response response) {
    response.then().statusCode(404).body("detail", is("Not found"));
  }

  // I4
  @Test
  @TestSecurity(
      user = "selling-iso-add",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-iso-add")})
  void aProductOrAUnitOfAnotherBusinessIsNotFoundWhenASellingUnitIsAdded() throws SQLException {
    Shop a = another();
    Shop b = shop("selling-iso-add");
    var ofA = stored(a);
    var ofB = stored(b);
    notFound(add(a.ham(), sellingUnit(b.crate(), "24", "2400")));
    notFound(add(a.ham(), sellingUnit(a.crate(), "24", "2400")));
    notFound(add(b.ham(), sellingUnit(a.crate(), "24", "2400")));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    add(b.ham(), sellingUnit(b.crate(), "24", "2400")).then().statusCode(201);
    assertEquals("Case 24 2400.00 true", stored(b).getLast());
  }

  // I4
  @Test
  @TestSecurity(
      user = "selling-iso-edit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-iso-edit")})
  void aSellingUnitIsFoundOnlyUnderItsOwnProductInItsOwnBusiness() throws SQLException {
    Shop a = another();
    Shop b = shop("selling-iso-edit");
    long rice;
    try (Connection c = source.getConnection()) {
      rice = ReportFixtures.product(c, b.tenant(), "Rice", "kg", "60");
    }
    var ofA = stored(a);
    var ofB = stored(b);
    notFound(edit(a.ham(), a.big(), priced("1", false)));
    notFound(edit(b.ham(), a.big(), priced("1", false)));
    notFound(edit(rice, b.big(), priced("1", false)));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    edit(b.ham(), b.big(), priced("1400", true)).then().statusCode(200);
    assertEquals("Box 12 1400.00 true", stored(b).getLast());
  }

  // I4
  @Test
  @TestSecurity(
      user = "selling-iso-tier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-iso-tier")})
  void aTierPriceIsSetOnlyOnTheBusinesssOwnSellingUnitAndTier() throws SQLException {
    Shop a = another();
    Shop b = shop("selling-iso-tier");
    try (Connection c = source.getConnection()) {
      SellingUnitFixtures.tierPrice(c, a.tenant(), a.big(), a.tier(), "1200");
    }
    var ofA = stored(a);
    var ofB = stored(b);
    for (Shop s : List.of(a, b)) {
      notFound(SellingUnitTierPriceApiTest.set(s.ham(), a.big(), b.tier(), "1"));
      notFound(SellingUnitTierPriceApiTest.set(s.ham(), a.big(), a.tier(), "1"));
      notFound(SellingUnitTierPriceApiTest.clear(s.ham(), a.big(), a.tier()));
    }
    notFound(SellingUnitTierPriceApiTest.set(b.ham(), b.big(), a.tier(), "1"));
    notFound(SellingUnitTierPriceApiTest.clear(b.ham(), b.big(), a.tier()));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    SellingUnitTierPriceApiTest.set(b.ham(), b.big(), b.tier(), "1250").then().statusCode(200);
    assertEquals(b.big() + " " + b.tier() + " 1250.00", stored(b).getLast());
  }

  // I5
  @Test
  @TestSecurity(
      user = "selling-iso-lines",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-iso-lines")})
  void aLineThatNamesAnotherBusinesssSellingUnitIsNotFoundAndNothingIsWritten()
      throws SQLException {
    Shop b = another();
    CaseShop a;
    try (Connection c = source.getConnection()) {
      a = CaseShop.make(c, "selling-iso-lines");
    }
    for (long theirs : new long[] {b.base(), b.big()}) {
      String mine = SellingUnitOrderingApiTest.by(a.crate(), "1");
      String line = SellingUnitOrderingApiTest.by(theirs, "1");
      notFound(SellingUnitOrderingApiTest.place(a.rosa(), mine, line));
      notFound(SellingUnitQuoteApiTest.create(a.base().rosa(), mine, line));
    }
    try (Connection c = source.getConnection()) {
      for (String table : List.of("sales_order", "quote"))
        assertEquals(
            0L,
            TestSql.one(
                    c, "SELECT count(*) AS n FROM " + table + " WHERE tenant_id = ?", a.tenant())
                .get("n"),
            table);
    }
    SellingUnitOrderingApiTest.placed(a.rosa(), SellingUnitOrderingApiTest.by(a.crate(), "1"));
  }
}
