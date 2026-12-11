package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.ham;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.DiscrepancyFixtures.Shop;

/**
 * A user who owns one business and somehow also has a staff row in another is the owner of the one
 * they own (ADR 0022, decision 1), and the other business is not found.
 */
@QuarkusTest
class OwnershipWinsApiTest {
  @Inject AgroalDataSource source;

  @Test
  @TestSecurity(
      user = "both-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "both-owner")})
  void ownershipWinsWhenAUserOwnsOneBusinessAndIsStaffOfAnother() throws SQLException {
    Shop mine;
    Shop theirs;
    long myOrder;
    long theirOrder;
    try (Connection c = source.getConnection()) {
      mine = DiscrepancyFixtures.shop(c, "both-owner");
      theirs = DiscrepancyFixtures.shop(c, "both-other-owner");
      long me;
      try (var s = c.prepareStatement("SELECT owner_user_id FROM business WHERE id = ?")) {
        s.setLong(1, mine.tenant());
        try (var r = s.executeQuery()) {
          r.next();
          me = r.getLong(1);
        }
      }
      TestOwners.addStaffRow(c, theirs.tenant(), me);
      myOrder = DiscrepancyFixtures.order(c, mine, mine.rosa(), "placed", ham(mine, "3")).id();
      theirOrder =
          DiscrepancyFixtures.order(c, theirs, theirs.rosa(), "placed", ham(theirs, "2")).id();
    }

    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("tenant.id", is((int) mine.tenant()))
        .body("role", is("owner"));

    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Renamed by the owner\",\"cutoff\":\"15:30\",\"deliveryDays\":[1,2]}")
        .put("/api/settings")
        .then()
        .statusCode(200)
        .body("id", is((int) mine.tenant()))
        .body("name", is("Renamed by the owner"));
    try (Connection c = source.getConnection()) {
      assertEquals("Renamed by the owner", name(c, mine.tenant()));
      assertEquals("Fixture business", name(c, theirs.tenant()));
    }

    given()
        .basePath("")
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.id", hasItem((int) myOrder))
        .body("items.id", not(hasItem((int) theirOrder)));
    given().basePath("").get("/api/orders/" + myOrder).then().statusCode(200);
    given().basePath("").get("/api/orders/" + theirOrder).then().statusCode(404);
  }

  private static String name(Connection c, long tenant) throws SQLException {
    try (var s = c.prepareStatement("SELECT name FROM business WHERE id = ?")) {
      s.setLong(1, tenant);
      try (var r = s.executeQuery()) {
        r.next();
        return r.getString(1);
      }
    }
  }
}
