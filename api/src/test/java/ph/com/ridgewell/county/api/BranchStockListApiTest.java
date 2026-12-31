package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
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

/** The stock of each branch as the business reads it (plan PI15, B-ST1 and B-BR5). */
@QuarkusTest
class BranchStockListApiTest {
  @Inject AgroalDataSource source;

  /** Main has 40 of the 250 g and Cebu 3, to order again at 5; Rosa buys at Cebu. */
  private record Two(StockShop shop, long main, long cebu) {
    String atMain() {
      return "?branchId=" + main;
    }

    String atCebu() {
      return "?branchId=" + cebu;
    }
  }

  private Two two(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      long main = BranchFixtures.first(c, s.tenant());
      long cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.stock(c, main, s.small(), "40");
      BranchFixtures.stock(c, cebu, s.small(), "3");
      TestSql.execute(
          c,
          "UPDATE stock_level SET reorder_point = 5 WHERE variant_id = ? AND tenant_id = ?",
          s.small(),
          s.tenant());
      BranchFixtures.move(c, s.rosa(), cebu);
      return new Two(s, main, cebu);
    }
  }

  /** The rows of a list, each as {@code "label at-its-branch on-hand"}. */
  private static List<String> rows(Response answer, String list, Two of) {
    return answer
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .<String>getList(
            list + ".collect { it.variantLabel + ' ' + it.branchId + ' ' + it.onHand }")
        .stream()
        .map(
            row ->
                row.replace(" " + of.main() + " ", " Main ").replace(" " + of.cebu() + " ", " Cebu "))
        .toList();
  }

  private static final List<String> EVERY =
      List.of("250 g Main 40", "250 g Cebu 3", "500 g Main 0", "500 g Cebu 0");

  // B-ST1
  @Test
  @TestSecurity(
      user = "branch-stock-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-stock-list")})
  void theStockIsListedPerBranchOrOfTheOneNamed() throws SQLException {
    var of = two("branch-stock-list");
    assertEquals(EVERY, rows(StockApi.list(""), "items", of));
    assertEquals(
        List.of("250 g Cebu 3", "500 g Cebu 0"), rows(StockApi.list(of.atCebu()), "items", of));
    assertEquals(EVERY, rows(StockApi.ofProduct(of.shop().tocino()), "variants", of));
    assertEquals(
        List.of("250 g Main 40", "500 g Main 0"),
        rows(StockApi.ofProduct(of.shop().tocino(), of.atMain()), "variants", of));
    // Each branch is judged by what is there.
    assertEquals(List.of("250 g Cebu 3"), rows(StockApi.list("?low=true"), "items", of));
    assertEquals(
        List.of(), rows(StockApi.list(of.atMain() + "&low=true"), "items", of));
  }

  // B-ST1: the two rows of a variant are on two pages
  @Test
  @TestSecurity(
      user = "branch-stock-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-stock-pages")})
  void aPageMayEndBetweenTheBranchesOfAVariantAndKeepsToTheOneNamed() throws SQLException {
    var of = two("branch-stock-pages");
    var first = StockApi.list("?limit=1");
    assertEquals(List.of("250 g Main 40"), rows(first, "items", of));
    var next = StockApi.list("?limit=2&after=" + first.path("nextCursor"));
    assertEquals(List.of("250 g Cebu 3", "500 g Main 0"), rows(next, "items", of));
    var cebu = StockApi.list(of.atCebu() + "&limit=1");
    assertEquals(List.of("250 g Cebu 3"), rows(cebu, "items", of));
    var last = StockApi.list(of.atCebu() + "&limit=1&after=" + cebu.path("nextCursor"));
    assertEquals(List.of("500 g Cebu 0"), rows(last, "items", of));
    last.then().body("nextCursor", nullValue());
  }

  // B-ST1
  @Test
  @TestSecurity(
      user = "branch-stock-variant",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-stock-variant")})
  void whatIsReadOfAVariantIsOfTheBranchNamed() throws SQLException {
    var of = two("branch-stock-variant");
    var s = of.shop();
    int main = (int) of.main();
    int cebu = (int) of.cebu();
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      StockShop.lotAt(c, BranchFixtures.level(c, of.main(), s.small()), "M1", null, "2");
      StockShop.lotAt(c, BranchFixtures.level(c, of.cebu(), s.small()), "C1", null, "1");
      s.order(c, s.rosa(), 1, "placed", line(s.smallPack(), "1"));
      s.order(c, s.ben(), 1, "placed", line(s.smallPack(), "2"));
      s.order(c, s.ben(), 2, "confirmed", line(s.smallPack(), "2"));
    }
    StockApi.movements(s.small(), "").then().body("items.branchId", contains(cebu, main));
    StockApi.movements(s.small(), of.atMain())
        .then()
        .statusCode(200)
        .body("items.branchId", contains(main));
    StockApi.openOrders(s.small())
        .then()
        .body("count", is(3))
        .body("items.branchId", containsInAnyOrder(cebu, main, main));
    StockApi.openOrders(s.small(), of.atCebu())
        .then()
        .statusCode(200)
        .body("count", is(1))
        .body("items.branchId", contains(cebu));
    LotApi.list(s.small()).then().body("items.code", contains("M1", "C1"));
    LotApi.list(s.small(), of.atCebu())
        .then()
        .statusCode(200)
        .body("items.code", contains("C1"))
        .body("items.branchId", contains(cebu));
  }

  // B-BR5
  @Test
  @TestSecurity(
      user = "branch-stock-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-stock-closed")})
  void aClosedBranchIsInNoListUnlessItIsNamed() throws SQLException {
    var of = two("branch-stock-closed");
    var s = of.shop();
    int cebu = (int) of.cebu();
    StockApi.adjust(
            s.small(),
            StockApi.at(
                of.cebu(),
                StockApi.adjustment("damaged", "3", null, UUID.randomUUID())))
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, of.cebu());
    }
    var main = List.of("250 g Main 40", "500 g Main 0");
    var closed = List.of("250 g Cebu 0", "500 g Cebu 0");
    assertEquals(main, rows(StockApi.list(""), "items", of));
    assertEquals(main, rows(StockApi.ofProduct(s.tocino()), "variants", of));
    StockApi.movements(s.small(), "").then().statusCode(200).body("items", empty());
    assertEquals(closed, rows(StockApi.list(of.atCebu()), "items", of));
    assertEquals(closed, rows(StockApi.ofProduct(s.tocino(), of.atCebu()), "variants", of));
    StockApi.movements(s.small(), of.atCebu())
        .then()
        .statusCode(200)
        .body("items.branchId", contains(cebu))
        .body("items.reason", contains("damaged"));
  }
}
