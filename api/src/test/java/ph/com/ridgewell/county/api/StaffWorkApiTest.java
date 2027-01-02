package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.ham;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.DiscrepancyFixtures.Shop;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Owners;

/** A staff member does the daily work of their business, and loses it the moment they are removed. */
@QuarkusTest
class StaffWorkApiTest {
  @Inject AgroalDataSource source;
  @Inject Owners owners;

  private static final String JSON = "application/json";

  private Shop shop(String ownerSubject, String staffSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      Shop shop = DiscrepancyFixtures.shop(c, ownerSubject);
      TestOwners.addStaff(c, shop.tenant(), staffSubject);
      return shop;
    }
  }

  private long order(Shop s, String status, String quantity) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.order(c, s, s.rosa(), status, ham(s, quantity)).id();
    }
  }

  @Test
  @TestSecurity(
      user = "work-reads",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "work-reads")})
  void aStaffMemberReadsWhatTheDailyWorkNeeds() throws SQLException {
    Shop s = shop("work-reads-owner", "work-reads");
    long placed = order(s, "placed", "3");
    String date;
    try (Connection c = source.getConnection()) {
      date = TestSql.one(c, "SELECT current_date::text AS d").get("d").toString();
    }
    given().basePath("").get("/api/orders").then().statusCode(200)
        .body("items.id", hasItem((int) placed));
    given().basePath("").get("/api/orders/" + placed).then().statusCode(200)
        .body("id", is((int) placed));
    given().basePath("").get("/api/orders/counts").then().statusCode(200)
        .body("placed.count", is(1));
    given().basePath("").get("/api/products").then().statusCode(200)
        .body("items.name", hasItem("Hamonado"));
    given().basePath("").get("/api/resellers").then().statusCode(200)
        .body("items.name", hasItems("Rosa", "Ben"));
    given().basePath("").get("/api/price-tiers").then().statusCode(200);
    given().basePath("").get("/api/quotes").then().statusCode(200);
    given().basePath("").get("/api/quotes/counts").then().statusCode(200);
    given().basePath("").get("/api/discrepancies").then().statusCode(200);
    given().basePath("").get("/api/production-run?date=" + date).then().statusCode(200);
    given().basePath("").get("/api/settings").then().statusCode(200)
        .body("name", is("Fixture business"));
    given().basePath("").get("/api/me").then().statusCode(200)
        .body("tenant.id", is((int) s.tenant()))
        .body("role", is("staff"));
  }

  @Test
  @TestSecurity(
      user = "work-orders",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "work-orders")})
  void aStaffMemberConfirmsDeliversAndMarksAnOrderPaid() throws SQLException {
    Shop s = shop("work-orders-owner", "work-orders");
    long order = order(s, "placed", "3");
    given().basePath("").post("/api/orders/" + order + "/confirm").then().statusCode(200)
        .body("status", is("confirmed"));
    given().basePath("").contentType(JSON).body("{\"paid\":false}")
        .post("/api/orders/" + order + "/deliver").then().statusCode(200)
        .body("status", is("delivered")).body("paid", is(false));
    given().basePath("").post("/api/orders/" + order + "/mark-paid").then().statusCode(200)
        .body("paid", is(true));
    long cancelled = order(s, "placed", "1");
    given().basePath("").post("/api/orders/" + cancelled + "/cancel").then().statusCode(200)
        .body("status", is("cancelled"));
  }

  // Plan PI17, B-Z1, T3
  @Test
  @TestSecurity(
      user = "work-online",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "work-online")})
  void aStaffMemberAsksPayMongoForThePaymentOfAnOrder() throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "work-online-owner");
      TestOwners.addStaff(c, s.tenant(), "work-online");
    }
    OnlineApi.checkAsMember(s.rosa().threeHundred())
        .then()
        .statusCode(200)
        .header("Cache-Control", "no-store")
        .body("id", is((int) s.rosa().threeHundred()))
        .body("onlinePayment", nullValue());
  }

  // Plan PI16, C-I1: the line is by who used the credit, not by who recorded the payment.
  @Test
  @TestSecurity(
      user = "work-credit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "work-credit")})
  void aStaffMemberPutsTheCreditOfAResellerOnAnOrder() throws SQLException {
    PaymentShop s;
    long staff;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "work-credit-owner");
      staff = TestOwners.addStaff(c, s.tenant(), "work-credit");
      PaymentFixtures.payment(c, s.tenant(), s.rosa().id(), "300", PaymentShop.TODAY);
    }
    PaymentApi.credit(s.rosa().threeHundred())
        .then()
        .statusCode(201)
        .body("paid", is(true))
        .body("payments[0].recordedByRole", is("owner"))
        .body("payments[0].allocations.byRole", contains("staff"));
    try (Connection c = source.getConnection()) {
      var line =
          TestSql.one(
              c,
              "SELECT actor_user_id AS by FROM payment_allocation WHERE tenant_id = ?",
              s.tenant());
      assertEquals(staff, line.get("by"));
    }
  }

  @Test
  @TestSecurity(
      user = "work-quotes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "work-quotes")})
  void aStaffMemberCreatesAndSendsAQuote() throws SQLException {
    Shop s = shop("work-quotes-owner", "work-quotes");
    long quote =
        given()
            .basePath("")
            .contentType(JSON)
            .body(
                "{\"resellerId\":"
                    + s.rosa()
                    + ",\"lines\":[{"
                    + baseOf(s.ham())
                    + ",\"quantity\":2}],\"expiresOn\":\""
                    + LocalDate.now().plusDays(7)
                    + "\"}")
            .post("/api/quotes")
            .then()
            .statusCode(201)
            .body("status", is("draft"))
            .extract()
            .jsonPath()
            .getLong("id");
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200)
        .body("status", is("sent"));
    given().basePath("").get("/api/quotes/" + quote).then().statusCode(200)
        .body("id", is((int) quote));
  }

  @Test
  @TestSecurity(
      user = "work-resellers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "work-resellers")})
  void aStaffMemberAddsAResellerAndReissuesALink() throws SQLException {
    Shop s = shop("work-resellers-owner", "work-resellers");
    var added =
        given()
            .basePath("")
            .contentType(JSON)
            .body("{\"name\":\"Added by staff\",\"mobile\":\"+639175550000\"}")
            .post("/api/resellers")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    String token = added.getString("token");
    given().basePath("").post("/api/resellers/" + added.getLong("id") + "/reissue-link").then()
        .statusCode(200)
        .body("token", not(token));
    given().basePath("").post("/api/resellers/" + s.rosa() + "/reissue-link").then()
        .statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "work-reports",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "work-reports")})
  void aStaffMemberFilesAndResolvesAShortDeliveryReport() throws SQLException {
    Shop s = shop("work-reports-owner", "work-reports");
    long toFile;
    long toResolve;
    try (Connection c = source.getConnection()) {
      toFile = DiscrepancyFixtures.delivered(c, s, s.rosa(), ham(s, "10")).id();
      var resolve = DiscrepancyFixtures.delivered(c, s, s.rosa(), ham(s, "10"));
      DiscrepancyFixtures.report(c, s, resolve, "reseller");
      toResolve = resolve.id();
    }
    DiscrepancyFixtures.fileAsOwner(
            toFile, DiscrepancyFixtures.body(DiscrepancyFixtures.line(s.ham(), "8")))
        .then()
        .statusCode(201)
        .body("filedBy", is("owner"));
    given().basePath("").get("/api/orders/" + toFile + "/discrepancy").then().statusCode(200);
    DiscrepancyFixtures.resolveAsOwner(toResolve, "approve", "{\"note\":\"Credited\"}")
        .then()
        .statusCode(200)
        .body("status", is("approved"));
  }

  /** A tracked product by the kilo, its other variants too, and a staff member of the business. */
  private StockShop stockShop(String staffSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      StockShop shop = StockShop.make(c, staffSubject + "-owner");
      TestOwners.addStaff(c, shop.tenant(), staffSubject);
      TestSql.execute(
          c, "UPDATE product SET stock_tracked = true WHERE id = ?", shop.longganisa());
      return shop;
    }
  }

  // Plan PI11, Z1
  @Test
  @TestSecurity(
      user = "work-stock-reads",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "work-stock-reads")})
  void aStaffMemberReadsTheStock() throws SQLException {
    StockShop s = stockShop("work-stock-reads");
    StockApi.list("").then().statusCode(200).body("items.id", contains((int) s.loose()));
    StockApi.ofProduct(s.longganisa()).then().statusCode(200).body("tracked", is(true));
    StockApi.movements(s.loose(), "").then().statusCode(200).body("items", empty());
    StockApi.openOrders(s.loose()).then().statusCode(200).body("count", is(0));
  }

  @Test
  @TestSecurity(
      user = "work-removed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "work-removed")})
  void aRemovedStaffMemberIsNotFoundAtOnceEverywhere() throws SQLException {
    Shop s = shop("work-removed-owner", "work-removed");
    long order = order(s, "placed", "3");
    given().basePath("").get("/api/orders/" + order).then().statusCode(200);
    given().basePath("").get("/api/settings").then().statusCode(200);
    given().basePath("").get("/api/me").then().statusCode(200).body("role", is("staff"));

    try (Connection c = source.getConnection()) {
      assertEquals(
          1,
          TestSql.execute(
              c,
              "DELETE FROM staff_member WHERE tenant_id = ? AND user_id = (SELECT user_id FROM"
                  + " external_identity WHERE subject = 'work-removed')",
              s.tenant()));
    }
    for (String path : new String[] {"/api/orders", "/api/orders/" + order, "/api/settings", "/api/products"})
      given().basePath("").get(path).then().statusCode(404).body("detail", is("Not found"));
    given().basePath("").post("/api/orders/" + order + "/confirm").then().statusCode(404);
    given().basePath("").put("/api/settings").then().statusCode(404);
    given().basePath("").get("/api/me").then().statusCode(200)
        .body("tenant", nullValue())
        .body("role", nullValue());
    var refusal = assertThrows(Refusal.class, () -> owners.settings("work-removed", new Requests.NamedBranch(Optional.empty())));
    assertEquals(Refusal.Kind.NOT_FOUND, refusal.kind());
  }

  // Plan PI19, C-Z1 (ADR 0028, 17)
  @Test
  @TestSecurity(
      user = "staff-stops-texts",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-stops-texts")})
  void aStaffMemberStopsTheTextsOfAReseller() throws SQLException {
    PaymentShop shop;
    try (Connection c = source.getConnection()) {
      shop = PaymentShop.make(c, "staff-stops-texts-owner");
      TestOwners.addStaff(c, shop.tenant(), "staff-stops-texts");
      TestSql.execute(c, "UPDATE reseller SET sms = true WHERE id = ?", shop.rosa().id());
    }
    SmsApi.stop(shop.rosa().id()).then().statusCode(200).body("sms", is(false));
  }
}
