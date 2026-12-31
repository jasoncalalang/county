package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Goods moved from one branch to another in one step (plan PI15, C-TR1 to C-TR6). */
@QuarkusTest
class TransferApiTest {
  @Inject AgroalDataSource source;

  /** A shop with 12 of the small tocino at its first branch and 3 at Cebu. */
  private record Two(StockShop shop, long main, long cebu) {
    static Two make(Connection c, String subject) throws SQLException {
      var shop = StockShop.make(c, subject);
      long main = BranchFixtures.first(c, shop.tenant());
      long cebu = BranchFixtures.cebu(c, shop.tenant());
      BranchFixtures.stock(c, main, shop.small(), "12");
      BranchFixtures.stock(c, cebu, shop.small(), "3");
      return new Two(shop, main, cebu);
    }
  }

  private Two two(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return Two.make(c, subject);
    }
  }

  // C-TR1
  @Test
  @TestSecurity(
      user = "transfer-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-owner")})
  void whatLeavesOneBranchIsAtTheOtherAndBothMovementsNameTheTransfer() throws SQLException {
    var two = two("transfer-owner");
    var s = two.shop();
    var answer =
        TransferApi.send(
            TransferApi.body(
                    two.main(), two.cebu(), UUID.randomUUID(), TransferApi.line(s.small(), "5"))
                .replaceFirst("\\{", "{\"note\":\"  By van \","));
    answer
        .then()
        .statusCode(201)
        .body("id", notNullValue())
        .body("fromBranchId", is((int) two.main()))
        .body("toBranchId", is((int) two.cebu()))
        .body("note", is("By van"))
        .body("at", notNullValue())
        .body("actorRole", is("owner"))
        .body("lines.size()", is(1))
        .body("lines[0].variantId", is((int) s.small()))
        .body("lines[0].productName", is("Tocino"))
        .body("lines[0].variantLabel", is("250 g"))
        .body("lines[0].unitName", is("Pack"))
        .body("lines[0].quantity", is(5));
    try (Connection c = source.getConnection()) {
      assertEquals("7", BranchFixtures.onHand(c, two.main(), s.small()));
      assertEquals("8", BranchFixtures.onHand(c, two.cebu(), s.small()));
      long transfer = answer.jsonPath().getLong("id");
      assertEquals(
          List.of("transfer_out Main Tocino none -5 7", "transfer_in Cebu Tocino none 5 8"),
          TransferApi.moved(c, transfer));
      assertEquals(
          1L,
          TestSql.one(
                  c,
                  "SELECT count(DISTINCT m.actor_user_id) AS n FROM stock_movement m JOIN"
                      + " stock_transfer t ON t.id = m.transfer_id AND t.actor_user_id ="
                      + " m.actor_user_id AND t.at = m.at WHERE t.id = ?",
                  transfer)
              .get("n"));
    }
  }

  // C-TR1 and T10: who moved it is told.
  @Test
  @TestSecurity(
      user = "transfer-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-staff")})
  void aStaffMembersTransferSaysItWasStaff() throws SQLException {
    Two two;
    try (Connection c = source.getConnection()) {
      two = Two.make(c, "transfer-staff-owner");
      TestSql.execute(
          c,
          "UPDATE app_user SET display_name = 'Liza' WHERE id = ?",
          TestOwners.addStaff(c, two.shop().tenant(), "transfer-staff"));
    }
    TransferApi.send(two.main(), two.cebu(), TransferApi.line(two.shop().small(), "12"))
        .then()
        .statusCode(201)
        .body("actorRole", is("staff"))
        .body("actorName", is("Liza"));
    try (Connection c = source.getConnection()) {
      assertEquals("0", BranchFixtures.onHand(c, two.main(), two.shop().small()));
      assertEquals("15", BranchFixtures.onHand(c, two.cebu(), two.shop().small()));
    }
  }
}
