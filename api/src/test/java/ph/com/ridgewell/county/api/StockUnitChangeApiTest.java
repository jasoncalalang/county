package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.by;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.change;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.save;
import static ph.com.ridgewell.county.api.StockApi.opening;
import static ph.com.ridgewell.county.api.StockShop.line;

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
import org.junit.jupiter.api.Test;

/** The unit of a product whose stock was counted in it (plan PI11, T23, N1 and N2). */
@QuarkusTest
class StockUnitChangeApiTest {
  private static final String COUNTED = "Unit cannot change once stock has been counted";

  @Inject AgroalDataSource source;

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  private long unit(StockShop s, String code) throws SQLException {
    try (Connection c = source.getConnection()) {
      return UnitFixtures.seeded(c, s.tenant(), code);
    }
  }

  /** What a save could write, the products' selling units included. */
  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      var stored = s.stored(c);
      stored.addAll(
          TestSql.rows(
              c, "SELECT * FROM selling_unit WHERE tenant_id = ? ORDER BY id", s.tenant()));
      return stored;
    }
  }

  private static void conflict(Response response, String detail) {
    response.then().statusCode(409).body("detail", is(detail));
  }

  // N1
  @Test
  @TestSecurity(
      user = "stock-unit-counted",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-unit-counted")})
  void aCountedProductKeepsItsUnitAlsoAfterItIsNoLongerTracked() throws SQLException {
    var s = shop("stock-unit-counted");
    long pack = unit(s, "pack");
    long kilo = unit(s, "kg");
    long piece = unit(s, "pc");
    StockApi.start(s.puto(), opening(s.plain(), "12", "0")).then().statusCode(200);
    StockApi.start(s.longganisa(), opening(s.loose(), "2.5", "0")).then().statusCode(200);
    var before = stored(s);

    for (long other : new long[] {kilo, piece})
      conflict(save(s.puto(), change("Puto Special", by(other), "0")), COUNTED);
    for (long whole : new long[] {pack, piece})
      conflict(save(s.longganisa(), change("Longganisa", by(whole), "0")), COUNTED);
    assertEquals(before, stored(s));

    StockApi.stop(s.puto()).then().statusCode(200);
    before = stored(s);
    conflict(save(s.puto(), change("Puto", by(kilo), "0")), COUNTED);
    assertEquals(before, stored(s));

    save(s.puto(), change("Puto Special", by(pack), "2"))
        .then()
        .statusCode(200)
        .body("name", is("Puto Special"));
  }

  // N1
  @Test
  @TestSecurity(
      user = "stock-unit-never",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-unit-never")})
  void aProductWhoseStockWasNeverCountedStillChangesItsUnit() throws SQLException {
    var s = shop("stock-unit-never");
    StockApi.start(s.longganisa(), opening(s.loose(), "2.5", "0")).then().statusCode(200);
    save(s.puto(), change("Puto", by(unit(s, "pc")), "0"))
        .then()
        .statusCode(200)
        .body("unit", is("pc"));
  }

  // N2
  @Test
  @TestSecurity(
      user = "stock-unit-reasons",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-unit-reasons")})
  void aCountedProductWithALineOrABiggerUnitIsRefusedForThatFirst() throws SQLException {
    var s = shop("stock-unit-reasons");
    long piece = unit(s, "pc");
    try (Connection c = source.getConnection()) {
      s.order(c, "cancelled", line(s.putoPack(), "1"));
    }
    StockApi.start(s.puto(), opening(s.plain(), "12", "0")).then().statusCode(200);
    StockApi.start(s.tocino(), opening(s.small(), "5", "0"), opening(s.large(), "5", "0"))
        .then()
        .statusCode(200);
    conflict(
        save(s.puto(), change("Puto", by(piece), "0")), "Unit cannot change after ordering");
    conflict(
        save(s.tocino(), change("Tocino", by(piece), "0")),
        "Base unit cannot change while the product has bigger selling units");
  }
}
