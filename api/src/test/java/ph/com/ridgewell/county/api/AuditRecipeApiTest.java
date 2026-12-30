package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.RecipeApi.made;
import static ph.com.ridgewell.county.api.RecipeApi.remove;
import static ph.com.ridgewell.county.api.RecipeApi.save;
import static ph.com.ridgewell.county.api.RecipeShop.part;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the audit log keeps of the owner's recipes (plan PI13, A21 and A31). */
@QuarkusTest
class AuditRecipeApiTest {
  private static final Instant AT = manila("2027-02-14T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return RecipeShop.make(c, subject);
    }
  }

  /** The changes of each entry of a business, oldest first. */
  private List<List<String>> changes(RecipeShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      List<List<String>> changes = new java.util.ArrayList<>();
      for (var entry : AuditRows.entries(c, s.tenant()))
        changes.add(AuditRows.changes(c, TestSql.id(entry)));
      return changes;
    }
  }

  // A21
  @Test
  @TestSecurity(
      user = "audit-recipe-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-recipe-saved")})
  void aSaveRecordsTheYieldAndThatTheIngredientsChangedButNotWhich() throws SQLException {
    var r = shop("audit-recipe-saved");
    var s = r.shop();
    var pork = part(r.pork().variant(), "10");
    var sugar = part(r.sugar().variant(), "1.5");
    clock.pin(AT);
    save(s.tocino(), s.small(), made("0", pork)).then().statusCode(422);
    save(s.tocino(), s.small(), made("48", pork, sugar)).then().statusCode(200);
    save(s.tocino(), s.small(), made("48.000", part(r.sugar().variant(), "1.500"), pork))
        .then()
        .statusCode(200);
    save(s.tocino(), s.small(), made("48", part(r.pork().variant(), "11"), sugar))
        .then()
        .statusCode(200);
    save(s.tocino(), s.small(), made("50", part(r.pork().variant(), "11"), sugar))
        .then()
        .statusCode(200);
    assertEquals(
        List.of(
            List.of("recipe_yield null -> 48", "recipe_ingredients null -> null"),
            List.of("recipe_ingredients null -> null"),
            List.of("recipe_yield 48 -> 50")),
        changes(r));
    try (Connection c = source.getConnection()) {
      for (var entry : AuditRows.entries(c, s.tenant())) {
        assertEquals("recipe_saved", entry.get("action"));
        assertEquals(s.tocino(), AuditRows.id(entry, "product_id"));
        assertEquals(s.small(), AuditRows.id(entry, "variant_id"));
        assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
        assertEquals(AT, AuditRows.instant(entry.get("at")));
      }
    }
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body("items.productName", contains("Tocino", "Tocino", "Tocino"))
        .body("items.variantLabel", contains("250 g", "250 g", "250 g"));
  }

  // A31
  @Test
  @TestSecurity(
      user = "audit-recipe-removed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-recipe-removed")})
  void aRemovalIsRecordedOnce() throws SQLException {
    var r = shop("audit-recipe-removed");
    var s = r.shop();
    try (Connection c = source.getConnection()) {
      r.tocino(c);
    }
    clock.pin(AT);
    remove(s.tocino(), s.small()).then().statusCode(204);
    remove(s.tocino(), s.small()).then().statusCode(204);
    remove(s.tocino(), s.large()).then().statusCode(204);
    try (Connection c = source.getConnection()) {
      var entry = AuditRows.only(c, s.tenant());
      assertEquals("recipe_removed", entry.get("action"));
      assertEquals(s.tocino(), AuditRows.id(entry, "product_id"));
      assertEquals(s.small(), AuditRows.id(entry, "variant_id"));
      assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, AuditRows.instant(entry.get("at")));
    }
    assertEquals(
        List.of(List.of("recipe_yield 48 -> null", "recipe_ingredients null -> null")),
        changes(r));
  }
}
