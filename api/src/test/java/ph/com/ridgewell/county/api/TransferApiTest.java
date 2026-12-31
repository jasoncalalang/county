package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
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

  /** The lots of a level by code, each as {@code "code expiry on-hand"}. */
  private static List<String> lots(Connection c, long level) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT code || ' ' || coalesce(expires_on::text, 'none') || ' ' || trim_scale(on_hand)"
                + " AS l FROM stock_lot WHERE level_id = ? ORDER BY id",
            level)
        .stream()
        .map(row -> (String) row.get("l"))
        .toList();
  }

  // C-TR2
  @Test
  @TestSecurity(
      user = "transfer-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-lot")})
  void aLotIsAtTheOtherBranchUnderItsCodeAndExpiry() throws SQLException {
    var two = two("transfer-lot");
    var s = two.shop();
    long there;
    long lot;
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      there = BranchFixtures.level(c, two.cebu(), s.small());
      lot =
          StockShop.lotAt(
              c, BranchFixtures.level(c, two.main(), s.small()), "A1", "2027-02-20", "10");
    }
    var answer =
        TransferApi.send(
            TransferApi.withLots(
                TransferApi.body(
                    two.main(), two.cebu(), UUID.randomUUID(), TransferApi.line(s.small(), "2")),
                TransferApi.lotLine(lot, "4")));
    answer
        .then()
        .statusCode(201)
        .body("lines.size()", is(2))
        .body("lines[0].quantity", is(2))
        .body("lines[0].lotId", nullValue())
        .body("lines[0].lotCode", is(""))
        .body("lines[0].expiresOn", nullValue())
        .body("lines[1].variantId", is((int) s.small()))
        .body("lines[1].productName", is("Tocino"))
        .body("lines[1].variantLabel", is("250 g"))
        .body("lines[1].unitName", is("Pack"))
        .body("lines[1].quantity", is(4))
        .body("lines[1].lotId", is((int) lot))
        .body("lines[1].lotCode", is("A1"))
        .body("lines[1].expiresOn", is("2027-02-20"));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("A1 2027-02-20 4"), lots(c, there));
      assertEquals(
          List.of(
              "transfer_out Main Tocino none -2 20",
              "transfer_in Cebu Tocino none 2 5",
              "transfer_out Main Tocino A1 -4 16",
              "transfer_in Cebu Tocino A1 4 9"),
          TransferApi.moved(c, answer.jsonPath().getLong("id")));
      assertEquals(
          List.of("A1 2027-02-20 6"),
          lots(c, BranchFixtures.level(c, two.main(), s.small())));
    }
  }

  // C-TR2
  @Test
  @TestSecurity(
      user = "transfer-lot-there",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-lot-there")})
  void aLotIsAddedToTheOneOfTheSameCodeAndExpiryAndToNoOther() throws SQLException {
    var two = two("transfer-lot-there");
    var s = two.shop();
    long there;
    long lot;
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      long here = BranchFixtures.level(c, two.main(), s.small());
      there = BranchFixtures.level(c, two.cebu(), s.small());
      StockShop.lotAt(c, there, "A1", "2027-03-20", "1");
      StockShop.lotAt(c, there, "a1", "2027-02-20", "0");
      StockShop.lotAt(c, there, "A1", null, "1");
      lot = StockShop.lotAt(c, here, "A1", "2027-02-20", "10");
    }
    TransferApi.sendLots(two.main(), two.cebu(), TransferApi.lotLine(lot, "10"))
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("A1 2027-03-20 1", "a1 2027-02-20 10", "A1 none 1"), lots(c, there));
    }
  }
}
