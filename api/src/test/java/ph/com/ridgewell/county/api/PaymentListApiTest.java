package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PaymentApi.line;
import static ph.com.ridgewell.county.api.PaymentApi.page;
import static ph.com.ridgewell.county.api.PaymentApi.payment;
import static ph.com.ridgewell.county.api.PaymentApi.with;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** The payments of a reseller, newest first (plan PI16, A-L1). */
@QuarkusTest
class PaymentListApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(manila(PaymentShop.TODAY + "T15:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, owner);
    }
  }

  /** So many payments of 1.00 to so much, without a line: the newest is of the most. */
  private void payments(PaymentShop s, long reseller, int count) throws SQLException {
    try (Connection c = source.getConnection()) {
      for (int amount = 1; amount <= count; amount++)
        PaymentFixtures.payment(
            c, s.tenant(), reseller, String.valueOf(amount), PaymentShop.TODAY);
    }
  }

  @Test
  @TestSecurity(
      user = "payment-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-list")})
  void thePaymentsComeNewestFirstWithWhatTheyWereForAndWhoRecordedThem() throws SQLException {
    var s = shop("payment-list");
    long rosa = s.rosa().id();
    page(rosa, "").then().statusCode(200).body("items", empty()).body("nextCursor", nullValue());
    long byStaff;
    try (Connection c = source.getConnection()) {
      long staff = TestOwners.addStaff(c, s.tenant(), "payment-list-staff");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Nena' WHERE id = ?", staff);
      TestSql.execute(
          c, "UPDATE app_user SET display_name = 'Aling Cora' WHERE id = ?", s.owner(c));
      byStaff =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO payment(tenant_id,reseller_id,amount,method,paid_on,actor_user_id,"
                      + "at,idempotency_key) VALUES (?, ?, 70, 'cash', '2026-12-30', ?,"
                      + " '2026-12-30T09:00:00Z', ?) RETURNING id",
                  s.tenant(),
                  rosa,
                  staff,
                  UUID.randomUUID()));
    }
    long placed = s.rosa().placed();
    long backDated =
        PaymentApi.record(
                rosa,
                with(
                    payment("900", line(s.rosa().fiveHundred(), "500"), line(placed, "150")),
                    "paidOn",
                    "\"2026-11-02\""))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    long wrong = PaymentApi.recorded(rosa, "20", line(s.rosa().thousand(), "20"));
    PaymentApi.recorded(s.ben().id(), "30");
    PaymentApi.voided(wrong, "\"Typed twice\"").then().statusCode(200);
    PaymentApi.cancel(placed).then().statusCode(200);

    page(rosa, "")
        .then()
        .statusCode(200)
        .body("size()", is(2))
        .body("nextCursor", nullValue())
        .body("items.id", contains((int) wrong, (int) backDated, (int) byStaff))
        .body("items.amount", contains(20.0f, 900.0f, 70.0f))
        .body("items.paidOn", contains("2026-12-31", "2026-11-02", "2026-12-30"))
        .body(
            "items.recordedAt",
            contains("2026-12-31T07:00:00Z", "2026-12-31T07:00:00Z", "2026-12-30T09:00:00Z"))
        .body("items.recordedByName", contains("Aling Cora", "Aling Cora", "Nena"))
        .body("items.recordedByRole", contains("owner", "owner", "staff"))
        .body("items.unapplied", contains(0.0f, 400.0f, 70.0f))
        .body("items[0].voided.reason", is("Typed twice"))
        .body("items[0].voided.byName", is("Aling Cora"))
        .body("items[0].allocations.counted", contains(false))
        .body("items[1].voided", nullValue())
        .body("items[1].allocations.orderNumber", contains(2, 4))
        .body("items[1].allocations.amount", contains(500.0f, 150.0f))
        .body("items[1].allocations.counted", contains(true, false))
        .body("items[2].allocations", empty());
  }

  // T17
  @Test
  @TestSecurity(
      user = "payment-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-pages")})
  void aPageHolds50UnlessAskedAndTheCursorGoesOnFromIt() throws SQLException {
    var s = shop("payment-pages");
    long rosa = s.rosa().id();
    payments(s, rosa, 51);
    var first = page(rosa, "");
    first.then().body("items", hasSize(50)).body("items[0].amount", is(51.0f));
    page(rosa, "?after=" + first.jsonPath().getString("nextCursor"))
        .then()
        .statusCode(200)
        .body("items.amount", contains(1.0f))
        .body("nextCursor", nullValue());

    List<Float> walked = new ArrayList<>();
    String after = "";
    do {
      var read = page(rosa, "?limit=20" + after).then().statusCode(200).extract().jsonPath();
      walked.addAll(read.getList("items.amount", Float.class));
      String next = read.getString("nextCursor");
      after = next == null ? null : "&after=" + next;
    } while (after != null);
    List<Float> expected = new ArrayList<>();
    for (int amount = 51; amount > 0; amount--) expected.add((float) amount);
    assertEquals(expected, walked);
  }

  // T18: a cursor is a place in a list, never whose list it is.
  @Test
  @TestSecurity(
      user = "payment-cursor",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-cursor")})
  void aCursorOfAnotherResellersPageShowsOnlyTheResellerAsked() throws SQLException {
    var other = shop("payment-cursor-" + UUID.randomUUID());
    var s = shop("payment-cursor");
    payments(s, s.ben().id(), 2);
    payments(other, other.rosa().id(), 2);
    payments(s, s.rosa().id(), 3);
    payments(other, other.rosa().id(), 2);
    String cursor = page(s.rosa().id(), "?limit=1").jsonPath().getString("nextCursor");
    page(s.rosa().id(), "?after=" + cursor).then().body("items.amount", contains(2.0f, 1.0f));
    page(s.ben().id(), "?after=" + cursor).then().body("items.amount", contains(2.0f, 1.0f));
    page(other.rosa().id(), "?after=" + cursor).then().statusCode(404);
    for (String path : List.of("/api/orders", "/api/resellers", "/api/stock/transfers"))
      given()
          .basePath("")
          .get(path + "?after=" + cursor)
          .then()
          .statusCode(422)
          .body("errors.after", is("Use the nextCursor of the previous page"));
  }
}
