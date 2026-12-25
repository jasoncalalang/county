package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.oneOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;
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
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The stock of one business and the owner and the staff of another (plan PI11, I1). */
@QuarkusTest
class StockIsolationTest {
  @Inject AgroalDataSource source;

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  private StockShop another() throws SQLException {
    return shop("stock-iso-a-" + UUID.randomUUID());
  }

  private static void notFound(Response response) {
    response.then().statusCode(404).body("detail", is("Not found"));
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-start",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-start")})
  void aProductOfAnotherBusinessIsNotTracked() throws SQLException {
    var b = shop("stock-iso-start");
    var a = another();
    var ofA = stored(a);
    notFound(StockApi.start(a.puto(), opening(a.plain(), "5", "0")));
    notFound(StockApi.start(a.puto(), opening(b.plain(), "5", "0")));
    notFound(StockApi.start(Long.MAX_VALUE, opening(b.plain(), "5", "0")));
    assertEquals(ofA, stored(a));
    StockApi.start(b.puto(), opening(b.plain(), "5", "0")).then().statusCode(200);
    assertEquals(ofA, stored(a));
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-stop",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-stop")})
  void aTrackedProductOfAnotherBusinessIsNotStopped() throws SQLException {
    var b = shop("stock-iso-stop");
    var a = another();
    try (Connection c = source.getConnection()) {
      for (long product : new long[] {a.puto(), b.puto()})
        TestSql.execute(c, "UPDATE product SET stock_tracked = true WHERE id = ?", product);
    }
    var ofA = stored(a);
    notFound(StockApi.stop(a.puto()));
    notFound(StockApi.stop(Long.MAX_VALUE));
    StockApi.stop(b.puto()).then().statusCode(200);
    assertEquals(ofA, stored(a));
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-start-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-start-staff")})
  void theStaffOfAnotherBusinessTrackNothing() throws SQLException {
    var b = another();
    var a = another();
    try (Connection c = source.getConnection()) {
      TestOwners.addStaff(c, b.tenant(), "stock-iso-start-staff");
    }
    var ofA = stored(a);
    StockApi.start(a.puto(), opening(a.plain(), "5", "0")).then().statusCode(403);
    StockApi.stop(a.puto()).then().statusCode(403);
    assertEquals(ofA, stored(a));
  }

  /** Every request about a variant that a member may make, on this one. */
  private static List<Response> ofVariant(long variant) {
    return List.of(
        StockApi.adjust(variant, "received", "5"),
        StockApi.count(variant, "9", "12"),
        StockApi.openOrders(variant),
        StockApi.movements(variant, ""));
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-variant",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-variant")})
  void aVariantOfAnotherBusinessIsNotFoundByItsOwner() throws SQLException {
    var b = shop("stock-iso-variant");
    othersVariantsAreNotFound(b);
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-variant-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-variant-staff")})
  void aVariantOfAnotherBusinessIsNotFoundByItsStaff() throws SQLException {
    var b = another();
    try (Connection c = source.getConnection()) {
      TestOwners.addStaff(c, b.tenant(), "stock-iso-variant-staff");
    }
    othersVariantsAreNotFound(b);
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-reorder",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-reorder")})
  void theReorderPointOfAnotherBusinessesVariantIsNotSet() throws SQLException {
    var b = shop("stock-iso-reorder");
    var a = another();
    try (Connection c = source.getConnection()) {
      for (StockShop each : List.of(a, b)) StockShop.track(c, each.plain(), "7");
    }
    var ofA = stored(a);
    notFound(StockApi.reorderAt(a.plain(), "5"));
    notFound(StockApi.reorderAt(Long.MAX_VALUE, "5"));
    assertEquals(ofA, stored(a));
    StockApi.reorderAt(b.plain(), "5").then().statusCode(200);
  }

  private void othersVariantsAreNotFound(StockShop b) throws SQLException {
    var a = another();
    try (Connection c = source.getConnection()) {
      for (StockShop each : List.of(a, b)) StockShop.track(c, each.plain(), "7");
    }
    var ofA = stored(a);
    for (long variant : new long[] {a.plain(), Long.MAX_VALUE})
      ofVariant(variant).forEach(StockIsolationTest::notFound);
    assertEquals(ofA, stored(a));
    for (var answer : ofVariant(b.plain())) answer.then().statusCode(is(oneOf(200, 201)));
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-counts",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-counts")})
  void aVariantOfAnotherBusinessIsRefusedAsAnUnknownOneIs() throws SQLException {
    var b = shop("stock-iso-counts");
    var a = another();
    var ofA = stored(a);
    var ofB = stored(b);
    var theirs = StockApi.start(b.puto(), opening(a.plain(), "5", "0"));
    var unknown = StockApi.start(b.puto(), opening(Long.MAX_VALUE, "5", "0"));
    theirs.then().statusCode(422);
    unknown.then().statusCode(422);
    assertEquals(unknown.asString(), theirs.asString());
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-read",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-read")})
  void theOwnerOfAnotherBusinessDoesNotReadAProductsStock() throws SQLException {
    var b = shop("stock-iso-read");
    var a = another();
    notFound(StockApi.ofProduct(a.tocino()));
    notFound(StockApi.ofProduct(Long.MAX_VALUE));
    StockApi.ofProduct(b.tocino()).then().statusCode(200);
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-list")})
  void theListHasTheStockOfTheCallersBusinessAlone() throws SQLException {
    var b = shop("stock-iso-list");
    var a = another();
    try (Connection c = source.getConnection()) {
      for (StockShop each : List.of(a, b))
        TestSql.execute(
            c, "UPDATE product SET stock_tracked = true WHERE id = ?", each.longganisa());
    }
    StockApi.list("").then().statusCode(200).body("items.id", contains((int) b.loose()));
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-read-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-read-staff")})
  void theStaffOfAnotherBusinessDoNotReadAProductsStock() throws SQLException {
    var b = another();
    var a = another();
    try (Connection c = source.getConnection()) {
      TestOwners.addStaff(c, b.tenant(), "stock-iso-read-staff");
    }
    notFound(StockApi.ofProduct(a.tocino()));
    StockApi.ofProduct(b.tocino()).then().statusCode(200);
  }

  // I1
  @Test
  @TestSecurity(
      user = "stock-iso-promised",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-promised")})
  void theOrdersOfAnotherBusinessPromiseNothingOfThisOnes() throws SQLException {
    var b = shop("stock-iso-promised");
    var a = another();
    try (Connection c = source.getConnection()) {
      a.order(c, "placed", line(a.smallPack(), "9"));
      b.order(c, "placed", line(b.smallPack(), "4"));
    }
    assertEquals(
        List.of("250 g 0 4 -4", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(b.tocino())));
  }

  // T3 and T14: what a link of one business can ask about the stock of another.
  @Test
  @TestSecurity(
      user = "stock-iso-link",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-iso-link")})
  void aResellerOfAnotherBusinessIsToldNothingOfItsStock() throws SQLException {
    var a = shop("stock-iso-link");
    var b = another();
    try (Connection c = source.getConnection()) {
      for (StockShop each : List.of(a, b)) StockShop.track(c, each.small(), "0");
    }
    long quote = StockQuoteApiTest.sent(a, by(a.smallPack(), "8"));
    var ofA = stored(a);

    var theirs = place(b.rosaToken(), by(a.smallPack(), "8"));
    notFound(theirs);
    assertEquals(
        place(b.rosaToken(), by(Long.MAX_VALUE, "8")).asString(), theirs.asString());
    notFound(StockQuoteApiTest.accept(b.rosaToken(), quote));

    assertEquals(ofA, stored(a));
    place(b.rosaToken(), by(b.smallPack(), "8")).then().statusCode(422);
    StockQuoteApiTest.accept(a.rosaToken(), quote).then().statusCode(422);
  }
}
