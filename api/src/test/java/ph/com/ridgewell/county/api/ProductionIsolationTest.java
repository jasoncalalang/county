package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductionApi.made;
import static ph.com.ridgewell.county.api.ProductionApi.madeFor;
import static ph.com.ridgewell.county.api.ProductionApi.page;
import static ph.com.ridgewell.county.api.ProductionApi.run;
import static ph.com.ridgewell.county.api.RecipeShop.part;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** What was made across tenants, and to whoever only holds a link (plan PI13, B25 and B26). */
@QuarkusTest
class ProductionIsolationTest {
  @Inject AgroalDataSource source;

  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = RecipeShop.make(c, subject);
      shop.tocino(c);
      return shop;
    }
  }

  private RecipeShop another() throws SQLException {
    return shop("production-iso-a-" + UUID.randomUUID());
  }

  /** A run of a business, of its 250 g, made by its owner. */
  private long madeBy(RecipeShop r) throws SQLException {
    try (Connection c = source.getConnection()) {
      return RecipeShop.run(c, r.shop().small(), AuditRows.owner(c, r.tenant()), "5");
    }
  }

  private List<Object> stored(RecipeShop r) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ProductionApi.stored(c, r.shop());
    }
  }

  private static void notFound(Response response) {
    response.then().statusCode(404).body("detail", is("Not found"));
  }

  // B26
  @Test
  @TestSecurity(
      user = "production-iso-made",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-iso-made")})
  void nothingIsMadeOfOrFromTheGoodsOfAnotherBusiness() throws SQLException {
    var b = shop("production-iso-made");
    var a = another();
    var ofA = stored(a);
    var ofB = stored(b);
    var own = part(b.pork().variant(), "10");
    notFound(ProductionApi.record(made(a.shop().small(), "48", own)));
    notFound(ProductionApi.record(made(a.shop().small(), "48")));
    notFound(
        ProductionApi.record(
            made(b.shop().small(), "48", own, part(a.sugar().variant(), "1"))));
    // Nothing used of it is no reason to say that there is one.
    notFound(ProductionApi.record(made(b.shop().small(), "48", part(a.sugar().variant(), "0"))));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    ProductionApi.record(made(b.shop().small(), "48", own)).then().statusCode(201);
    assertEquals(ofA, stored(a));
  }

  // B26
  @Test
  @TestSecurity(
      user = "production-iso-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-iso-key")})
  void aKeyAnotherBusinessUsedIsNotUsed() throws SQLException {
    var b = shop("production-iso-key");
    var a = another();
    madeBy(a);
    UUID key;
    try (Connection c = source.getConnection()) {
      key =
          (UUID)
              TestSql.one(
                      c, "SELECT idempotency_key AS k FROM production_run WHERE tenant_id = ?",
                      a.tenant())
                  .get("k");
    }
    ProductionApi.record(made(b.shop().small(), "48", key))
        .then()
        .statusCode(201)
        .body("produced", is(48));
  }

  // B26
  @Test
  @TestSecurity(
      user = "production-iso-read",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-iso-read")})
  void whatAnotherBusinessMadeIsNeitherListedNorFound() throws SQLException {
    var b = shop("production-iso-read");
    var a = another();
    page("").then().statusCode(200).body("items", empty());
    long ofA = madeBy(a);
    long ofB = madeBy(b);
    long laterOfA = madeBy(a);
    page("").then().statusCode(200).body("items.id", contains((int) ofB));
    // A cursor made for the other's run moves within one's own.
    String after =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(("[\"r\"," + laterOfA + "]").getBytes(UTF_8));
    page("?after=" + after).then().statusCode(200).body("items.id", contains((int) ofB));
    notFound(run(ofA));
    notFound(run(laterOfA));
    run(ofB).then().statusCode(200);
  }

  // B26
  @Test
  @TestSecurity(
      user = "production-iso-day",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-iso-day")})
  void whatAnotherBusinessMadeForADayIsNotMadeForOnesOwn() throws SQLException {
    var b = shop("production-iso-day");
    var a = another();
    LocalDate day;
    try (Connection c = source.getConnection()) {
      for (var each : List.of(a, b))
        each.shop().order(c, "confirmed", StockShop.line(each.shop().smallCase(), "2"));
      day =
          LocalDate.parse(
              TestSql.one(c, "SELECT (current_date + 1)::text AS d").get("d").toString());
      TestSql.execute(
          c,
          "INSERT INTO production_run(tenant_id,branch_id,variant_id,product_name,variant_label,"
              + "unit_name,produced,for_date,actor_user_id,at,idempotency_key) SELECT id, "
              + TestSql.firstBranch("business.id")
              + ", ?, 'Tocino',"
              + " '250 g', 'Pack', 11, ?::date, owner_user_id, now(), ? FROM business WHERE id = ?",
          a.shop().small(),
          day.toString(),
          UUID.randomUUID(),
          a.tenant());
    }
    ProductionApi.record(madeFor(day, made(b.shop().small(), "7"))).then().statusCode(201);
    given()
        .basePath("")
        .get("/api/production-run?date=" + day)
        .then()
        .statusCode(200)
        .body("lines.variantId", contains((int) b.shop().small()))
        .body("lines.made", contains(7))
        .body("lines.left", contains(41));
  }

  // B25
  @Test
  void aResellersLinkTokenAsTheBearerIsUnauthorizedForWhatItsOwnShopMade() throws SQLException {
    var a = another();
    long made = madeBy(a);
    var ofA = stored(a);
    Supplier<RequestSpecification> as =
        () ->
            given()
                .basePath("")
                .contentType("application/json")
                .header("Authorization", "Bearer " + a.shop().rosaToken());
    for (var response :
        List.of(
            as.get().body(made(a.shop().small(), "5")).post("/api/production-runs"),
            as.get().get("/api/production-runs"),
            as.get().get("/api/production-runs/" + made))) response.then().statusCode(401);
    assertEquals(ofA, stored(a));
  }

  // B25
  @Test
  @TestSecurity(
      user = "production-iso-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-iso-owner")})
  void theOwnerMakesAndReadsWhatTheStaffDo() throws SQLException {
    var r = shop("production-iso-owner");
    long id =
        ProductionApi.record(made(r.shop().small(), "5"))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    page("").then().statusCode(200).body("items.id", contains((int) id));
    run(id).then().statusCode(200);
  }
}
