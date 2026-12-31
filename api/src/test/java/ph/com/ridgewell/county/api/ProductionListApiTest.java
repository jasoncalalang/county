package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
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
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the business reads of what it made (plan PI13, B15). */
@QuarkusTest
class ProductionListApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var r = RecipeShop.make(c, subject);
      r.tocino(c);
      return r;
    }
  }

  private static int i(long id) {
    return Math.toIntExact(id);
  }

  private static void named(Connection c, long user, String name) throws SQLException {
    TestSql.execute(c, "UPDATE app_user SET display_name = ? WHERE id = ?", name, user);
  }

  // B15
  @Test
  @TestSecurity(
      user = "runs-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "runs-pages")})
  void whatWasMadeComesNewestFirstOnceEachWithWhoMadeItAndNotWhatWentIn() throws SQLException {
    var r = shop("runs-pages-owner");
    var s = r.shop();
    long first;
    try (Connection c = source.getConnection()) {
      long owner = AuditRows.owner(c, r.tenant());
      named(c, owner, "Jo");
      named(c, TestOwners.addStaff(c, r.tenant(), "runs-pages"), "Ana");
      first = RecipeShop.run(c, s.small(), owner, "5");
    }
    clock.pin(manila("2027-02-14T07:00:00"));
    long second =
        ProductionApi.record(madeFor(LocalDate.of(2027, 2, 16), made(s.loose(), "1.25")))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    // The clock may go back; the order is the one they were written in.
    clock.pin(manila("2027-02-13T07:00:00"));
    long third =
        ProductionApi.record(made(s.small(), "48", part(r.pork().variant(), "10")))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    var newest = page("?limit=2");
    newest
        .then()
        .statusCode(200)
        .body("items.id", contains(i(third), i(second)))
        .body(
            "items[0].keySet()",
            containsInAnyOrder(
                "id",
                "branchId",
                "at",
                "forDate",
                "variantId",
                "productName",
                "variantLabel",
                "unitName",
                "produced",
                "actorName",
                "actorRole"))
        .body("items.at", contains("2027-02-12T23:00:00Z", "2027-02-13T23:00:00Z"))
        .body("items.forDate", contains(nullValue(), is("2027-02-16")))
        .body("items.variantId", contains(i(s.small()), i(s.loose())))
        .body("items.productName", contains("Tocino", "Longganisa"))
        .body("items.variantLabel", contains("250 g", ""))
        .body("items.unitName", contains("Pack", "Kilo"))
        .body("items.produced", contains(48, 1.25f))
        .body("items.actorName", contains("Ana", "Ana"))
        .body("items.actorRole", contains("staff", "staff"));
    String after = newest.path("nextCursor");
    assertEquals("[\"r\"," + second + "]", new String(Base64.getUrlDecoder().decode(after), UTF_8));
    page("?limit=2&after=" + after)
        .then()
        .statusCode(200)
        .body("items.id", contains(i(first)))
        .body("items.actorName", contains("Jo"))
        .body("items.actorRole", contains("owner"))
        .body("nextCursor", nullValue());
  }

  // B15
  @Test
  @TestSecurity(
      user = "runs-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "runs-none")})
  void aBusinessThatMadeNothingHasNoRunAndAnUnknownOneIsNotFound() throws SQLException {
    shop("runs-none");
    page("").then().statusCode(200).body("items", empty()).body("nextCursor", nullValue());
    for (long unknown : new long[] {0, Long.MAX_VALUE})
      run(unknown).then().statusCode(404).body("detail", is("Not found"));
  }

  // B15, and B14 for the reading of one
  @Test
  @TestSecurity(
      user = "runs-one",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "runs-one")})
  void oneRunIsReadWithWhatWentInAsItWasWhateverBecameOfTheRecipe() throws SQLException {
    var r = shop("runs-one");
    var s = r.shop();
    String answered =
        ProductionApi.record(
                made(
                    s.small(),
                    "96",
                    part(r.pork().variant(), "22"),
                    part(r.vinegar().variant(), "0.5")))
            .then()
            .statusCode(201)
            .extract()
            .asString();
    long id = io.restassured.path.json.JsonPath.from(answered).getLong("id");
    run(id)
        .then()
        .statusCode(200)
        .body("yield", is(48))
        .body("lines.productName", contains("Pork", "Sugar", "Casing", "Vinegar"))
        .body("lines.planned", contains(20, 3, 100, 0))
        .body("lines.used", contains(22, 0, 0, 0.5f));
    assertEquals(answered, run(id).asString());
    given().basePath("").delete("/api/products/" + s.tocino() + "/variants/" + s.small() + "/recipe")
        .then()
        .statusCode(204);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product SET name = 'Pork belly' WHERE name = 'Pork'"
          + " AND tenant_id = ?", r.tenant());
    }
    assertEquals(answered, run(id).asString());
  }

  // Plan PI15, A-N1
  @Test
  @TestSecurity(
      user = "runs-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "runs-branch")})
  void whatWasMadeSaysWhichBranchMadeIt() throws SQLException {
    var r = shop("runs-branch");
    var s = r.shop();
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, r.tenant());
      cebu = BranchFixtures.cebu(c, r.tenant());
      StockShop.track(c, s.small(), "8");
    }
    long atCebu =
        ProductionApi.record(StockApi.at(cebu, made(s.small(), "5")))
            .then()
            .statusCode(201)
            .body("branchId", is(i(cebu)))
            .extract()
            .jsonPath()
            .getLong("id");
    long atMain =
        ProductionApi.record(StockApi.at(main, made(s.small(), "3")))
            .then()
            .statusCode(201)
            .body("branchId", is(i(main)))
            .extract()
            .jsonPath()
            .getLong("id");
    ProductionApi.record(StockApi.at(main, made(s.small(), "2")))
        .then()
        .statusCode(201)
        .body("branchId", is(i(main)));
    page("").then().statusCode(200).body("items.branchId", contains(i(main), i(main), i(cebu)));
    // B-PR2
    page("?branchId=" + main).then().statusCode(200).body("items.branchId", contains(i(main), i(main)));
    var first = page("?limit=1&branchId=" + main);
    page("?limit=1&branchId=" + main + "&after=" + first.path("nextCursor"))
        .then()
        .statusCode(200)
        .body("items.id", contains(i(atMain)))
        .body("nextCursor", nullValue());
    page("?branchId=" + cebu).then().statusCode(200).body("items.id", contains(i(atCebu)));
    ProductionApi.run(atCebu).then().statusCode(200).body("branchId", is(i(cebu)));
    try (Connection c = source.getConnection()) {
      assertEquals(cebu, BranchFixtures.branchOf(c, "production_run", atCebu));
      assertEquals(main, BranchFixtures.branchOf(c, "production_run", atMain));
      assertEquals(
          List.of("produced 5 13", "produced 3 11", "produced 2 13"),
          StockShop.movements(c, s.small()));
    }
  }
}
