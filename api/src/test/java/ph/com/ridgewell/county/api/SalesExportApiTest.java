package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.ReportFixtures.Line;

/**
 * Plan PI8, X5 to X8: the sales files. Sales are delivered orders only, dated by delivery date;
 * every test reads the same business, built by {@link #world}.
 */
@QuarkusTest
class SalesExportApiTest {
  @Inject AgroalDataSource source;

  /**
   * December 2026: Ana (0917 000 0001) has two delivered orders, one paid, and a confirmed one;
   * another Ana (0917 000 0002) one delivered, unpaid; Ben one delivered, paid, at a tier price,
   * and one delivered on 30 November; Cora only a placed and a cancelled one. Hamonado was sold as
   * "Ham" before it was renamed; Longganisa is sold by the kilogram.
   */
  private long world(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "100");
      long sausage = ReportFixtures.product(c, tenant, "Longganisa", "kg", "99.99");
      long ana = ReportFixtures.reseller(c, tenant, "Ana", "+639170000001");
      long otherAna = ReportFixtures.reseller(c, tenant, "Ana", "+639170000002");
      long ben = ReportFixtures.reseller(c, tenant, "Ben", "+639170000003");
      long cora = ReportFixtures.reseller(c, tenant, "Cora", "+639170000004");
      Instant placed = Instant.parse("2026-11-20T01:00:00Z");
      LocalDate dec5 = LocalDate.parse("2026-12-05");
      LocalDate dec6 = LocalDate.parse("2026-12-06");
      LocalDate dec7 = LocalDate.parse("2026-12-07");
      ReportFixtures.order(
          c, tenant, ana, 1, "delivered", dec5, placed, true, "",
          new Line(ham, "Ham", "pack", "2", "100"));
      ReportFixtures.order(
          c, tenant, ana, 2, "delivered", dec6, placed, false, "",
          new Line(ham, "Ham", "pack", "1", "100"),
          new Line(sausage, "Longganisa", "kg", "0.333", "99.99"));
      ReportFixtures.order(
          c, tenant, ana, 3, "confirmed", dec6, placed, false, "",
          new Line(ham, "Ham", "pack", "1", "100"));
      ReportFixtures.order(
          c, tenant, otherAna, 4, "delivered", dec5, placed, false, "",
          new Line(sausage, "Longganisa", "kg", "1.5", "99.99"));
      ReportFixtures.order(
          c, tenant, ben, 5, "delivered", dec7, placed, true, "",
          new Line(ham, "Hamonado", "pack", "1", "90"));
      ReportFixtures.order(
          c, tenant, ben, 6, "delivered", LocalDate.parse("2026-11-30"), placed, true, "",
          new Line(ham, "Hamonado", "pack", "1", "100"));
      ReportFixtures.order(
          c, tenant, cora, 7, "placed", dec5, placed, false, "",
          new Line(ham, "Hamonado", "pack", "1", "100"));
      ReportFixtures.order(
          c, tenant, cora, 8, "cancelled", dec6, placed, false, "",
          new Line(ham, "Hamonado", "pack", "1", "100"));
      return tenant;
    }
  }

  static List<String> file(String name) {
    return file(name, "");
  }

  /** The same with more of a query: {@code "&branchId=1"}. */
  private static List<String> file(String name, String more) {
    var response =
        given()
            .basePath("")
            .accept("text/csv")
            .get("/api/exports/" + name + "?from=2026-12-01&to=2026-12-31" + more);
    response
        .then()
        .statusCode(200)
        .header(
            "Content-Disposition",
            "attachment; filename=\"county-" + name + "-2026-12-01-to-2026-12-31.csv\"")
        .header("X-Content-Type-Options", "nosniff");
    return ReportFixtures.records(ReportFixtures.text(response.asByteArray()));
  }

  @Test
  @TestSecurity(
      user = "sales-by-reseller",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-by-reseller")})
  void salesByResellerCountsDeliveredOrdersOnlyOneRowPerResellerByName() throws SQLException {
    world("sales-by-reseller");
    assertEquals(
        List.of(
            "\"Reseller\",\"Mobile\",\"Orders\",\"Sales\",\"Paid\",\"Unpaid\"",
            "\"Ana\",\"0917 000 0001\",2,333.30,200.00,133.30",
            "\"Ana\",\"0917 000 0002\",1,149.99,0.00,149.99",
            "\"Ben\",\"0917 000 0003\",1,90.00,90.00,0.00"),
        file("sales-by-reseller"));
  }

  @Test
  @TestSecurity(
      user = "sales-by-product",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-by-product")})
  void salesByProductIsOneRowPerProductUnderItsCurrentNameInPriceListOrder() throws SQLException {
    world("sales-by-product");
    assertEquals(
        List.of(
            "\"Product\",\"Unit\",\"Quantity\",\"Sales\",\"Variant\"",
            "\"Hamonado\",\"pack\",4,390.00,\"\"",
            "\"Longganisa\",\"kg\",1.833,183.29,\"\""),
        file("sales-by-product"));
  }

  @Test
  @TestSecurity(
      user = "sales-by-date",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-by-date")})
  void salesByDateIsOneRowPerDeliveryDateWithADeliveredOrder() throws SQLException {
    world("sales-by-date");
    assertEquals(
        List.of(
            "\"Delivery date\",\"Orders\",\"Sales\",\"Paid\",\"Unpaid\"",
            "2026-12-05,2,349.99,200.00,149.99",
            "2026-12-06,1,133.30,0.00,133.30",
            "2026-12-07,1,90.00,90.00,0.00"),
        file("sales-by-date"));
  }

  /** Abuse case A8: the names the sales files carry are text cells, guarded like the orders file's. */
  @Test
  @TestSecurity(
      user = "sales-formulas",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-formulas")})
  void theSalesFilesGuardAResellerOrProductNameThatASpreadsheetWouldEvaluate()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "sales-formulas");
      long minus = ReportFixtures.product(c, tenant, "-2+3", "pack", "10");
      long evil =
          ReportFixtures.reseller(
              c, tenant, "=HYPERLINK(\"http://evil.test\",\"x\")", "+639171234567");
      ReportFixtures.order(
          c, tenant, evil, 1, "delivered", LocalDate.parse("2026-12-02"),
          Instant.parse("2026-12-01T00:00:00Z"), false, "",
          new Line(minus, "-2+3", "pack", "1", "10"));
    }
    assertEquals(
        List.of(
            "\"Reseller\",\"Mobile\",\"Orders\",\"Sales\",\"Paid\",\"Unpaid\"",
            "\"'=HYPERLINK(\"\"http://evil.test\"\",\"\"x\"\")\",\"0917 123 4567\",1,10.00,0.00,10.00"),
        file("sales-by-reseller"));
    assertEquals(
        List.of("\"Product\",\"Unit\",\"Quantity\",\"Sales\",\"Variant\"", "\"'-2+3\",\"pack\",1,10.00,\"\""),
        file("sales-by-product"));
  }

  /** The sum of one column of a file's records after its header; no cell here holds a comma. */
  private static BigDecimal sum(
      List<String> records, int column, java.util.function.Predicate<String[]> keep) {
    return records.stream()
        .skip(1)
        .map(r -> r.split(","))
        .filter(keep)
        .map(cells -> new BigDecimal(cells[column]))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  @Test
  @TestSecurity(
      user = "sales-agree",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-agree")})
  void theThreeSalesFilesAddUpToTheDeliveredLineTotalsOfTheOrdersFile() throws SQLException {
    world("sales-agree");
    var delivered = sum(file("orders"), 11, cells -> cells[3].equals("delivered"));
    assertEquals(new BigDecimal("573.29"), delivered);
    assertEquals(delivered, sum(file("sales-by-reseller"), 3, cells -> true));
    assertEquals(delivered, sum(file("sales-by-product"), 3, cells -> true));
    assertEquals(delivered, sum(file("sales-by-date"), 2, cells -> true));
  }

  // Plan PI9, R1 and X1
  @Test
  @TestSecurity(
      user = "sales-product-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-product-units")})
  void aProductSoldUnderTwoNamesOfItsUnitIsOneRowUnderTheNameOfTodayGuardedLikeAnyText()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "sales-product-units");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long tray = UnitFixtures.unit(c, tenant, "Tray", false);
      UnitFixtures.put(c, ham, tray);
      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      for (int number = 1; number <= 2; number++) {
        ReportFixtures.order(
            c,
            tenant,
            rosa,
            number,
            "delivered",
            LocalDate.parse("2026-12-05"),
            Instant.parse("2026-12-04T02:00:00Z"),
            true,
            "",
            new Line(ham, "Hamonado", number == 1 ? "Tray" : "=1+1", "2", "120.00"));
        UnitFixtures.rename(c, tray, "=1+1");
      }
    }
    assertEquals(
        List.of(
            "\"Product\",\"Unit\",\"Quantity\",\"Sales\",\"Variant\"",
            "\"Hamonado\",\"'=1+1\",4,480.00,\"\""),
        file("sales-by-product"));
  }

  // Plan PI9, X3
  @Test
  @TestSecurity(
      user = "sales-product-selling",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-product-selling")})
  void aProductSoldByTheCaseAndByThePackIsOneRowInPacks() throws SQLException {
    try (Connection c = source.getConnection()) {
      CaseShop s = CaseShop.make(c, "sales-product-selling");
      long order =
          SellingUnitOrderingApiTest.placed(
              s.ben(),
              SellingUnitOrderingApiTest.by(s.crate(), "2"),
              SellingUnitOrderingApiTest.by(s.pack(), "5"));
      TestSql.execute(
          c,
          "UPDATE sales_order SET status = 'delivered', delivered_at = now(), delivery_date ="
              + " '2026-12-05' WHERE id = ?",
          order);
    }
    assertEquals(
        List.of(
            "\"Product\",\"Unit\",\"Quantity\",\"Sales\",\"Variant\"", "\"Hamonado\",\"pack\",53,5400.00,\"\""),
        file("sales-by-product"));
  }

  // Plan PI10, R3 and R4
  @Test
  @TestSecurity(
      user = "sales-variants",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-variants")})
  void eachVariantIsARowUnderItsLabelOfTodayAlsoBesideARetiredOneOfTheSameLabel()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      SizeShop s = SizeShop.make(c, "sales-variants");
      long crate = SellingUnitFixtures.sold(c, s.small(), s.crate(), 24, "2700");
      long order =
          SellingUnitOrderingApiTest.placed(
              s.ben(),
              SellingUnitOrderingApiTest.by(s.kg(), "1.5"),
              SellingUnitOrderingApiTest.by(s.largePack(), "3"),
              SellingUnitOrderingApiTest.by(crate, "1"),
              SellingUnitOrderingApiTest.by(s.smallPack(), "2"));
      TestSql.execute(
          c,
          "UPDATE sales_order SET status = 'delivered', delivered_at = now(), delivery_date ="
              + " '2026-12-05' WHERE id = ?",
          order);
      TestSql.execute(
          c,
          "UPDATE product_variant SET label = '=1+1', active = id <> ? WHERE product_id = ?",
          s.small(),
          s.ham());
    }
    assertEquals(
        List.of(
            "\"Product\",\"Unit\",\"Quantity\",\"Sales\",\"Variant\"",
            "\"Hamonado\",\"pack\",26,2940.00,\"'=1+1\"",
            "\"Hamonado\",\"pack\",3,660.00,\"'=1+1\"",
            "\"Rice\",\"kg\",1.5,149.99,\"\""),
        file("sales-by-product"));
  }

  // Plan PI13, A14
  @Test
  @TestSecurity(
      user = "sales-not-for-sale",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-not-for-sale")})
  void aProductThatIsNotForSaleIsInNoFileAndOnNoStatement() throws SQLException {
    world("sales-not-for-sale");
    long ana;
    try (Connection c = source.getConnection()) {
      long tenant =
          TestSql.id(
              TestSql.one(
                  c,
                  "SELECT b.id FROM business b JOIN external_identity e ON e.user_id ="
                      + " b.owner_user_id WHERE e.subject = 'sales-not-for-sale'"));
      RecipeShop.notForSale(c, tenant, "Flour", "kg");
      ana =
          TestSql.id(
              TestSql.one(
                  c,
                  "SELECT min(id) AS id FROM reseller WHERE tenant_id = ? AND name = 'Ana'",
                  tenant));
    }
    assertEquals(3, file("sales-by-product").size());
    for (String name :
        List.of("orders", "sales-by-reseller", "sales-by-product", "sales-by-date")) {
      String text = String.join("\n", file(name));
      assertFalse(text.contains("Flour"), text);
    }
    String statement =
        given()
            .basePath("")
            .get("/api/resellers/" + ana + "/statement?from=2026-12-01&to=2026-12-31")
            .then()
            .statusCode(200)
            .body("orders.size()", is(2))
            .extract()
            .asString();
    assertFalse(statement.contains("Flour"), statement);
  }

  // Plan PI15, C-F1
  @Test
  @TestSecurity(
      user = "sales-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-branch")})
  void theSalesFilesAreOfTheOrdersOfTheBranchNamedUnderTheColumnsTheyHad() throws SQLException {
    long tenant = world("sales-branch");
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, tenant);
      cebu = BranchFixtures.cebu(c, tenant);
      // Ana's of the 6th and Ben's of the 7th.
      TestSql.execute(
          c,
          "UPDATE sales_order SET branch_id = ? WHERE tenant_id = ? AND number IN (2, 5)",
          cebu,
          tenant);
      BranchFixtures.close(c, cebu);
    }
    String atCebu = "&branchId=" + cebu;
    assertEquals(
        List.of(
            "\"Reseller\",\"Mobile\",\"Orders\",\"Sales\",\"Paid\",\"Unpaid\"",
            "\"Ana\",\"0917 000 0001\",1,133.30,0.00,133.30",
            "\"Ben\",\"0917 000 0003\",1,90.00,90.00,0.00"),
        file("sales-by-reseller", atCebu));
    assertEquals(
        List.of(
            "\"Product\",\"Unit\",\"Quantity\",\"Sales\",\"Variant\"",
            "\"Hamonado\",\"pack\",2,190.00,\"\"",
            "\"Longganisa\",\"kg\",0.333,33.30,\"\""),
        file("sales-by-product", atCebu));
    assertEquals(
        List.of(
            "\"Delivery date\",\"Orders\",\"Sales\",\"Paid\",\"Unpaid\"",
            "2026-12-06,1,133.30,0.00,133.30",
            "2026-12-07,1,90.00,90.00,0.00"),
        file("sales-by-date", atCebu));
    assertEquals(
        List.of(
            "\"Delivery date\",\"Orders\",\"Sales\",\"Paid\",\"Unpaid\"",
            "2026-12-05,2,349.99,200.00,149.99"),
        file("sales-by-date", "&branchId=" + main));
    assertEquals(4, file("sales-by-date").size());
  }

  // Plan PI16, A-S2 and T16
  @Test
  @TestSecurity(
      user = "sales-payments",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sales-payments")})
  void theSalesFilesAddUpWhatIsPaidAndHoldNoTextOfAPayment() throws SQLException {
    try (Connection c = source.getConnection()) {
      PaymentFixtures.paidInEveryWay(c, PaymentShop.make(c, "sales-payments"));
    }
    var byReseller = file("sales-by-reseller");
    var byDate = file("sales-by-date");
    assertEquals(
        List.of(
            "\"Reseller\",\"Mobile\",\"Orders\",\"Sales\",\"Paid\",\"Unpaid\"",
            "\"Ben\",\"0917 123 4568\",3,1800.00,0.00,1800.00",
            "\"Rosa\",\"0917 123 4567\",3,1800.00,1450.50,349.50"),
        byReseller);
    assertEquals(
        List.of(
            "\"Delivery date\",\"Orders\",\"Sales\",\"Paid\",\"Unpaid\"",
            "2026-12-28,2,2000.00,1000.00,1000.00",
            "2026-12-29,2,1000.00,150.50,849.50",
            "2026-12-30,2,600.00,300.00,300.00"),
        byDate);
    for (var name : List.of("sales-by-reseller", "sales-by-date", "sales-by-product", "orders"))
      assertFalse(String.join("", file(name)).contains("Secret"), name);
  }
}
