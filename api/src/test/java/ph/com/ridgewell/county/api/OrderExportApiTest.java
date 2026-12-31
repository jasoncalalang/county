package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.ReportFixtures.Line;

/** Plan PI8, X1 to X4: the orders file, one record per order line of every order in the period. */
@QuarkusTest
class OrderExportApiTest {
  @Inject AgroalDataSource source;

  static final String HEADER =
      "\"Order\",\"Placed at (Manila)\",\"Delivery date\",\"Status\",\"Paid\",\"Reseller\","
          + "\"Mobile\",\"Product\",\"Unit\",\"Quantity\",\"Unit price\",\"Line total\",\"Note\","
          + "\"Contains\",\"Base quantity\",\"Base unit\",\"Variant\"";

  private static Response orders(String from, String to) {
    return given()
        .basePath("")
        .accept("text/csv")
        .queryParam("from", from)
        .queryParam("to", to)
        .get("/api/exports/orders");
  }

  private static List<String> records(Response response) {
    response.then().statusCode(200);
    return ReportFixtures.records(ReportFixtures.text(response.asByteArray()));
  }

  @Test
  @TestSecurity(
      user = "export-orders",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-orders")})
  void theOrdersFileIsAnAttachmentWithOneExactRecordPerLineAndNoLink() throws SQLException {
    String rosaToken;
    String benToken;
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "export-orders");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long sausage = ReportFixtures.product(c, tenant, "Longganisa", "kg", "99.99");
      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      long ben = ReportFixtures.reseller(c, tenant, "Ben", "+639181234567");
      rosaToken = ReportFixtures.token(c, rosa);
      benToken = ReportFixtures.token(c, ben);
      ReportFixtures.order(
          c,
          tenant,
          rosa,
          1,
          "placed",
          LocalDate.parse("2026-12-05"),
          Instant.parse("2026-12-04T02:05:09.123456Z"),
          false,
          "",
          new Line(ham, "Hamonado", "pack", "2", "120.00"));
      ReportFixtures.order(
          c,
          tenant,
          ben,
          2,
          "delivered",
          LocalDate.parse("2026-12-06"),
          Instant.parse("2026-12-05T06:00:00Z"),
          true,
          "Gate 2",
          new Line(ham, "Hamonado", "pack", "1", "120.00"),
          new Line(sausage, "Longganisa", "kg", "1.5", "99.99"));
    }
    var response = orders("2026-12-01", "2026-12-31");
    response
        .then()
        .statusCode(200)
        .header("Content-Type", "text/csv; charset=utf-8")
        .header(
            "Content-Disposition",
            "attachment; filename=\"county-orders-2026-12-01-to-2026-12-31.csv\"")
        .header("X-Content-Type-Options", "nosniff")
        .header("Cache-Control", "no-store")
        .header("Referrer-Policy", "no-referrer");
    assertEquals(
        List.of(
            HEADER,
            "1,2026-12-04 10:05:09,2026-12-05,placed,no,\"Rosa\",\"0917 123 4567\",\"Hamonado\","
                + "\"pack\",2,120.00,240.00,\"\",1,2,\"pack\",\"\"",
            "2,2026-12-05 14:00:00,2026-12-06,delivered,yes,\"Ben\",\"0918 123 4567\","
                + "\"Hamonado\",\"pack\",1,120.00,120.00,\"Gate 2\",1,1,\"pack\",\"\"",
            "2,2026-12-05 14:00:00,2026-12-06,delivered,yes,\"Ben\",\"0918 123 4567\","
                + "\"Longganisa\",\"kg\",1.5,99.99,149.99,\"Gate 2\",1,1.5,\"kg\",\"\""),
        records(response));
    String bytes = ReportFixtures.text(response.asByteArray());
    assertFalse(bytes.contains(rosaToken));
    assertFalse(bytes.contains(benToken));
    assertFalse(bytes.contains("/order/"));
  }

  @Test
  @TestSecurity(
      user = "export-orders-bounds",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-orders-bounds")})
  void theFirstAndLastDaysAreInTheDaysBesideThemAreOutAndAnEmptyPeriodIsTheHeaderAlone()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "export-orders-bounds");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "10");
      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      Instant placed = Instant.parse("2026-11-01T00:00:00Z");
      String[] days = {"2026-11-30", "2026-12-01", "2026-12-15", "2026-12-31", "2027-01-01"};
      for (int i = 0; i < days.length; i++)
        ReportFixtures.order(
            c,
            tenant,
            rosa,
            i + 1,
            "confirmed",
            LocalDate.parse(days[i]),
            placed,
            false,
            "",
            new Line(ham, "Hamonado", "pack", "1", "10"));
    }
    var records = records(orders("2026-12-01", "2026-12-31"));
    assertEquals(4, records.size());
    assertEquals(
        List.of("2026-12-01", "2026-12-15", "2026-12-31"),
        records.subList(1, 4).stream().map(r -> r.split(",")[2]).toList());
    assertEquals(List.of(HEADER), records(orders("2026-10-01", "2026-10-31")));
  }

  @Test
  @TestSecurity(
      user = "export-orders-status",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-orders-status")})
  void aCancelledOrderIsInAndPlacedAtIsTheManilaWallTime() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "export-orders-status");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "10");
      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      ReportFixtures.order(
          c,
          tenant,
          rosa,
          7,
          "cancelled",
          LocalDate.parse("2026-12-10"),
          Instant.parse("2026-12-08T16:30:00Z"),
          false,
          "",
          new Line(ham, "Hamonado", "pack", "3", "10"));
    }
    var records = records(orders("2026-12-01", "2026-12-31"));
    assertEquals(2, records.size());
    assertTrue(
        records.get(1).startsWith("7,2026-12-09 00:30:00,2026-12-10,cancelled,no,"),
        records.get(1));
  }

  @Test
  @TestSecurity(
      user = "export-orders-formulas",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-orders-formulas")})
  void textThatASpreadsheetWouldEvaluateLeavesAsOneGuardedCell() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "export-orders-formulas");
      long minus = ReportFixtures.product(c, tenant, "-2+3,\"x\"", "pack", "10");
      long evil =
          ReportFixtures.reseller(
              c, tenant, "=HYPERLINK(\"http://evil.test\",\"x\")", "+639171234567");
      Instant placed = Instant.parse("2026-12-01T00:00:00Z");
      ReportFixtures.order(
          c,
          tenant,
          evil,
          1,
          "placed",
          LocalDate.parse("2026-12-02"),
          placed,
          false,
          "@SUM(1+1)",
          new Line(minus, "-2+3,\"x\"", "pack", "1", "10"));
      ReportFixtures.order(
          c,
          tenant,
          evil,
          2,
          "placed",
          LocalDate.parse("2026-12-03"),
          placed,
          false,
          "\n+cmd",
          new Line(minus, "-2+3,\"x\"", "pack", "1", "10"));
    }
    var records = records(orders("2026-12-01", "2026-12-31"));
    assertEquals(3, records.size(), "one record per line, whatever the cells hold");
    String reseller = "\"'=HYPERLINK(\"\"http://evil.test\"\",\"\"x\"\")\"";
    String product = "\"'-2+3,\"\"x\"\"\"";
    assertEquals(
        "1,2026-12-01 08:00:00,2026-12-02,placed,no,"
            + reseller
            + ",\"0917 123 4567\","
            + product
            + ",\"pack\",1,10.00,10.00,\"'@SUM(1+1)\",1,1,\"pack\",\"\"",
        records.get(1));
    assertEquals(
        "2,2026-12-01 08:00:00,2026-12-03,placed,no,"
            + reseller
            + ",\"0917 123 4567\","
            + product
            + ",\"pack\",1,10.00,10.00,\"'\n+cmd\",1,1,\"pack\",\"\"",
        records.get(2));
  }

  // Plan PI9, X1
  @Test
  @TestSecurity(
      user = "export-orders-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-orders-units")})
  void aLinesUnitIsTheNameItWasOrderedByGuardedLikeAnyText() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "export-orders-units");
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
            HEADER,
            "1,2026-12-04 10:00:00,2026-12-05,delivered,yes,\"Rosa\",\"0917 123 4567\","
                + "\"Hamonado\",\"Tray\",2,120.00,240.00,\"\",1,2,\"Tray\",\"\"",
            "2,2026-12-04 10:00:00,2026-12-05,delivered,yes,\"Rosa\",\"0917 123 4567\","
                + "\"Hamonado\",\"'=1+1\",2,120.00,240.00,\"\",1,2,\"'=1+1\",\"\""),
        records(orders("2026-12-01", "2026-12-31")));
  }

  // Plan PI9, X2
  @Test
  @TestSecurity(
      user = "export-orders-selling",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-orders-selling")})
  void aLineSaysWhatItsUnitContainedInTheNamesOfTheDayItWasOrdered() throws SQLException {
    CaseShop s;
    try (Connection c = source.getConnection()) {
      s = CaseShop.make(c, "export-orders-selling");
    }
    var order =
        SellingUnitOrderingApiTest.place(
                s.ben(),
                SellingUnitOrderingApiTest.by(s.crate(), "2"),
                SellingUnitOrderingApiTest.by(s.pack(), "5"))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    String day = order.getString("deliveryDate");
    var before = records(orders(day, day));
    assertEquals(HEADER, before.getFirst());
    assertEquals(
        List.of(
            "\"Hamonado\",\"pack\",5,120.00,600.00,\"\",1,5,\"pack\",\"\"",
            "\"Hamonado\",\"Case\",2,2400.00,4800.00,\"\",24,48,\"pack\",\"\""),
        before.stream().skip(1).map(r -> r.substring(r.indexOf("\"Hamonado\""))).toList());
    try (Connection c = source.getConnection()) {
      UnitFixtures.rename(c, UnitFixtures.seeded(c, s.tenant(), "pack"), "packet");
    }
    assertEquals(before, records(orders(day, day)));
  }

  // Plan PI10, R2 and R4
  @Test
  @TestSecurity(
      user = "export-orders-variants",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-orders-variants")})
  void aLineEndsWithTheLabelItsVariantHadGuardedLikeAnyText() throws SQLException {
    SizeShop s;
    try (Connection c = source.getConnection()) {
      s = SizeShop.make(c, "export-orders-variants");
      TestSql.execute(c, "UPDATE product_variant SET label = '=1+1' WHERE id = ?", s.large());
    }
    String day =
        SellingUnitOrderingApiTest.place(
                s.ben(),
                SellingUnitOrderingApiTest.by(s.smallPack(), "2"),
                SellingUnitOrderingApiTest.by(s.largePack(), "3"))
            .then()
            .statusCode(201)
            .extract()
            .path("deliveryDate");
    var before = records(orders(day, day));
    assertEquals(HEADER, before.getFirst());
    assertEquals(
        List.of("1,2,\"pack\",\"250 g\"", "1,3,\"pack\",\"'=1+1\""),
        before.stream().skip(1).map(r -> r.substring(r.indexOf(",\"\",") + 4)).toList());
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product_variant SET label = 'Small' WHERE id = ?", s.small());
    }
    assertEquals(before, records(orders(day, day)));
  }

  /** The orders file of December 2026 at a branch. */
  private static List<String> atBranch(long branch) {
    return records(
        given()
            .basePath("")
            .accept("text/csv")
            .get("/api/exports/orders?from=2026-12-01&to=2026-12-31&branchId=" + branch));
  }

  // Plan PI15, C-F1 and C-F2
  @Test
  @TestSecurity(
      user = "export-orders-branches",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-orders-branches")})
  void withTwoBranchesALineEndsWithWhereItsOrderIsAndTheFileIsOfTheOneNamed() throws SQLException {
    long tenant;
    long main;
    long order;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "export-orders-branches");
      main = BranchFixtures.first(c, tenant);
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      Instant placed = Instant.parse("2026-12-01T00:00:00Z");
      LocalDate day = LocalDate.parse("2026-12-05");
      Line line = new Line(ham, "Hamonado", "pack", "1", "120");
      ReportFixtures.order(c, tenant, rosa, 1, "placed", day, placed, false, "", line);
      order = ReportFixtures.order(c, tenant, rosa, 2, "placed", day, placed, false, "", line);
    }
    String rest =
        ",2026-12-01 08:00:00,2026-12-05,placed,no,\"Rosa\",\"0917 123 4567\",\"Hamonado\","
            + "\"pack\",1,120.00,120.00,\"\",1,1,\"pack\",\"\"";
    // With one branch there is nothing to tell apart: the file has the columns it had.
    assertEquals(List.of(HEADER, "1" + rest, "2" + rest), atBranch(main));
    long evil;
    try (Connection c = source.getConnection()) {
      evil = BranchFixtures.open(c, tenant, List.of("=cmd")).getFirst();
      BranchFixtures.at(c, "sales_order", order, evil);
    }
    String header = HEADER + ",\"Branch\"";
    String first = "1" + rest + ",\"Main\"";
    String second = "2" + rest + ",\"'=cmd\"";
    assertEquals(List.of(header, first, second), records(orders("2026-12-01", "2026-12-31")));
    assertEquals(List.of(header, first), atBranch(main));
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, evil);
    }
    // A closed branch is still where they were, and a period of no order has the column too.
    assertEquals(List.of(header, second), atBranch(evil));
    assertEquals(List.of(header), records(orders("2026-10-01", "2026-10-31")));
  }

  // Plan PI16, A-S2
  @Test
  @TestSecurity(
      user = "export-orders-payments",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "export-orders-payments")})
  void aLineSaysYesOnlyForAnOrderThatOwesNothing() throws SQLException {
    try (Connection c = source.getConnection()) {
      PaymentFixtures.paidInEveryWay(c, PaymentShop.make(c, "export-orders-payments"));
    }
    var records = records(orders("2026-12-01", "2027-01-31"));
    assertEquals(HEADER, records.get(0));
    assertEquals(
        List.of(
            "1 delivered yes",
            "5 delivered no",
            "2 delivered no",
            "6 delivered no",
            "3 delivered yes",
            "7 delivered no",
            "4 placed yes",
            "8 cancelled no"),
        records.stream()
            .skip(1)
            .map(line -> line.split(","))
            .map(cells -> cells[0] + " " + cells[3] + " " + cells[4])
            .toList());
  }
}
