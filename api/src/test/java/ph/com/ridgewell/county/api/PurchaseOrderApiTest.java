package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PurchaseApi.createOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.line;
import static ph.com.ridgewell.county.api.PurchaseApi.order;
import static ph.com.ridgewell.county.api.PurchaseApi.orderId;
import static ph.com.ridgewell.county.api.PurchaseApi.readOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.saveOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.with;
import static ph.com.ridgewell.county.api.PurchaseApi.without;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the business writes down to order of a supplier (plan PI14, P1 to P6 and G1). */
@QuarkusTest
class PurchaseOrderApiTest {
  private static final Instant AT = manila("2027-01-05T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinTheClock() {
    clock.pin(AT);
  }

  @AfterEach
  void releaseTheClock() {
    clock.release();
  }

  private PurchaseShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PurchaseShop.make(c, subject);
    }
  }

  private void sql(String statement, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, statement, args);
    }
  }

  private List<Object> stored(PurchaseShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  private static void refused(Map<String, Object> body, String field) {
    refused(createOrder(body), body, field);
  }

  /** Refused on this field alone, in words that do not repeat what was sent in it. */
  private static void refused(Response response, Map<String, Object> body, String field) {
    String answer =
        response
            .then()
            .statusCode(422)
            .body("errors.keySet()", contains(field))
            .extract()
            .asString();
    var sent = sent(body, field);
    // What is shorter may be in the words of any answer.
    if (sent != null && sent.toString().length() > 3)
      assertFalse(
          answer.contains(sent.toString()), "the answer repeats what was sent in " + field);
  }

  /** What a body holds at the path of an error, such as {@code lines[1].cost}. */
  private static Object sent(Map<String, Object> body, String field) {
    var ofALine = Pattern.compile("lines\\[(\\d+)]\\.(\\w+)").matcher(field);
    if (!ofALine.matches()) return body.get(field);
    var line = ((List<?>) body.get("lines")).get(Integer.parseInt(ofALine.group(1)));
    return ((Map<?, ?>) line).get(ofALine.group(2));
  }

  // P1: 1.5 of 33.33 is 49.995, half up 50.00
  @Test
  @TestSecurity(
      user = "po-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-created")})
  void aPurchaseOrderIsADraftOfItsLinesAsTheCatalogCallsThem() throws SQLException {
    var s = shop("po-created");
    var body =
        with(
            with(
                order(
                    s.supplier(), s.tenSacks(), line(s.shop().loose(), s.kilo(), 1, "1.5", "33.33")),
                "expectedOn",
                "2027-01-12"),
            "note",
            " Before noon ");
    var made =
        createOrder(body)
            .then()
            .statusCode(201)
            .body("number", is(1))
            .body("status", is("draft"))
            .body("revision", is(1))
            .body("supplierId", is((int) s.supplier()))
            .body("supplierName", is("Acme"))
            .body("expectedOn", is("2027-01-12"))
            .body("note", is("Before noon"))
            .body("createdAt", is("2027-01-05T02:00:00Z"))
            .body("orderedAt", nullValue())
            .body("closedAt", nullValue())
            .body("lines.productName", contains("Flour", "Longganisa"))
            .body("lines.variantLabel", contains("", ""))
            .body("lines.unitName", contains("Sack", "Kilo"))
            .body("lines.fractional", contains(false, true))
            .body("lines.contains", contains(25, 1))
            .body("lines.baseUnitName", contains("Kilo", "Kilo"))
            .extract()
            .jsonPath();
    assertEquals(List.of(s.flour().variant(), s.shop().loose()), made.getList("lines.variantId", Long.class));
    assertEquals(List.of(s.sack(), s.kilo()), made.getList("lines.unitId", Long.class));
    amounts("10 1.5", made.getList("lines.quantity", BigDecimal.class));
    amounts("1250.50 33.33", made.getList("lines.cost", BigDecimal.class));
    amounts("12505.00 50.00", made.getList("lines.total", BigDecimal.class));
    amounts("250 1.5", made.getList("lines.baseQuantity", BigDecimal.class));
    amounts("12555.00", List.of(made.getObject("total", BigDecimal.class)));
    try (Connection c = source.getConnection()) {
      var order =
          TestSql.one(c, "SELECT * FROM purchase_order WHERE tenant_id = ?", s.tenant());
      assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(order, "created_by_user_id"));
      assertEquals(null, order.get("supplier_name"));
    }
  }

  private static void amounts(String expected, List<BigDecimal> actual) {
    var wanted = java.util.Arrays.stream(expected.split(" ")).map(BigDecimal::new).toList();
    assertEquals(wanted.size(), actual.size());
    for (int i = 0; i < wanted.size(); i++)
      assertEquals(0, wanted.get(i).compareTo(actual.get(i)), wanted + " and not " + actual);
  }

  // P1
  @Test
  @TestSecurity(
      user = "po-own-words",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-own-words")})
  void whatTheServerSaysOfAPurchaseOrderIsNotReadFromTheRequest() throws SQLException {
    var s = shop("po-own-words");
    Map<String, Object> body = order(s.supplier(), with(s.tenSacks(), "total", 1));
    body.put("number", 99);
    body.put("total", 1);
    body.put("status", "ordered");
    body.put("revision", 7);
    body.put("supplierName", "Bayan");
    body.put("createdAt", "2020-01-01T00:00:00Z");
    var made =
        createOrder(body)
            .then()
            .statusCode(201)
            .body("number", is(1))
            .body("status", is("draft"))
            .body("revision", is(1))
            .body("supplierName", is("Acme"))
            .body("createdAt", is("2027-01-05T02:00:00Z"))
            .extract()
            .jsonPath();
    amounts("12505", List.of(made.getObject("total", BigDecimal.class)));
    amounts("12505", made.getList("lines.total", BigDecimal.class));
  }

  // P2
  @Test
  @TestSecurity(
      user = "po-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-refused")})
  void whatAPurchaseOrderDoesNotTakeIsRefusedOnThatFieldAndUsesNoNumber() throws SQLException {
    var s = shop("po-refused");
    var good = order(s.supplier(), s.tenSacks());
    var line = s.tenSacks();
    var before = stored(s);
    refused(without(good, "supplierId"), "supplierId");
    refused(with(good, "note", "x".repeat(201)), "note");
    refused(without(good, "lines"), "lines");
    refused(with(good, "lines", List.of()), "lines");
    refused(with(good, "lines", Collections.nCopies(51, line)), "lines");
    refused(with(good, "lines", List.of(line, line)), "lines[1].variantId");
    for (String field : List.of("variantId", "unitId", "contains", "quantity", "cost"))
      refused(with(good, "lines", List.of(without(line, field))), "lines[0]." + field);
    for (Object contains : List.of(0, 1001, new BigDecimal("2.5"), new BigDecimal("1e400")))
      refused(with(good, "lines", List.of(with(line, "contains", contains))), "lines[0].contains");
    for (String quantity : List.of("0", "-1", "9999.001", "1.5", "1e400", "1e-400"))
      refused(with(good, "lines", List.of(with(line, "quantity", new BigDecimal(quantity)))),
          "lines[0].quantity");
    var loose = line(s.flour().variant(), s.kilo(), 1, "1", "50");
    refused(with(good, "lines", List.of(with(loose, "quantity", new BigDecimal("1.0005")))),
        "lines[0].quantity");
    refused(with(good, "lines", List.of(with(loose, "contains", 2))), "lines[0].contains");
    for (String cost : List.of("-0.01", "0.001", "10000000000", "1e400", "1e-400"))
      refused(with(good, "lines", List.of(with(line, "cost", new BigDecimal(cost)))),
          "lines[0].cost");
    refused(with(good, "lines", List.of(with(line, "cost", new BigDecimal("9999999999.99")))), "lines");
    // Kilo takes fractions and Pack does not: half a Kilo of 3 Pack is no number of packs.
    refused(with(good, "lines", List.of(line(s.shop().small(), s.kilo(), 3, "1", "5"))),
        "lines[0].unitId");
    assertEquals(before, stored(s));
    createOrder(with(good, "lines", List.of(with(line, "cost", 0), line(s.shop().small(), s.crate(), 24, "9999", "5"))))
        .then()
        .statusCode(201)
        .body("number", is(1));
  }

  // P2: the locks are held while the lines are checked, so what is sent must not take long to read
  @Test
  @TestSecurity(
      user = "po-tiny-cost",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-tiny-cost")})
  void aCostOfFarTooManyDecimalsIsRefusedAtOnce() throws SQLException {
    var s = shop("po-tiny-cost");
    long id = orderId(order(s.supplier(), s.tenSacks()));
    var before = stored(s);
    var tiny =
        order(s.supplier(), with(s.tenSacks(), "cost", new BigDecimal("1e-50000000")));
    for (Supplier<Response> sent :
        List.<Supplier<Response>>of(() -> createOrder(tiny), () -> saveOrder(id, tiny)))
      refused(
          assertTimeoutPreemptively(Duration.ofSeconds(5), sent::get), tiny, "lines[0].cost");
    assertEquals(before, stored(s));
  }

  // P2
  @Test
  @TestSecurity(
      user = "po-unknown",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-unknown")})
  void aSupplierAVariantOrAUnitThatIsNotThereIsNotFound() throws SQLException {
    var s = shop("po-unknown");
    var good = order(s.supplier(), s.tenSacks());
    var before = stored(s);
    createOrder(with(good, "supplierId", Long.MAX_VALUE)).then().statusCode(404);
    for (String field : List.of("variantId", "unitId"))
      createOrder(with(good, "lines", List.of(with(s.tenSacks(), field, Long.MAX_VALUE))))
          .then()
          .statusCode(404);
    assertEquals(before, stored(s));
    createOrder(good).then().statusCode(201);
  }

  // P2, on 5 January 2027
  @Test
  @TestSecurity(
      user = "po-expected",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-expected")})
  void theExpectedDateIsAtMostAYearBackAndTwoAhead() throws SQLException {
    var s = shop("po-expected");
    var good = order(s.supplier(), s.tenSacks());
    var before = stored(s);
    for (String date :
        List.of(
            "2026-01-04", "2029-01-06", "10000-01-01", "+999999999-12-31", "2027-02-30", "soon", ""))
      refused(with(good, "expectedOn", date), "expectedOn");
    assertEquals(before, stored(s));
    for (String date : new String[] {"2026-01-05", "2029-01-05", null})
      createOrder(with(order(s.supplier(), s.tenSacks()), "expectedOn", date))
          .then()
          .statusCode(201)
          .body("expectedOn", is(date));
  }

  // P5
  @Test
  @TestSecurity(
      user = "po-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-retired")})
  void whatIsRetiredIsNotBoughtButByTheProductsOwnUnit() throws SQLException {
    var s = shop("po-retired");
    var byTheKilo = line(s.flour().variant(), s.kilo(), 1, "2.5", "50");
    sql("UPDATE unit SET active = false WHERE id IN (?, ?)", s.kilo(), s.crate());
    long retired;
    try (Connection c = source.getConnection()) {
      retired = PurchaseFixtures.supplier(c, s.tenant(), "Bayan");
    }
    sql("UPDATE supplier SET active = false WHERE id = ?", retired);
    sql("UPDATE product_variant SET active = false WHERE id = ?", s.shop().large());
    sql("UPDATE product SET active = false WHERE id = ?", s.shop().puto());
    var before = stored(s);
    refused(order(retired, byTheKilo), "supplierId");
    var ofPacks = line(s.shop().large(), s.pack(), 1, "1", "5");
    refused(order(s.supplier(), byTheKilo, ofPacks), "lines[1].variantId");
    refused(order(s.supplier(), with(ofPacks, "variantId", s.shop().plain())), "lines[0].variantId");
    refused(order(s.supplier(), line(s.shop().small(), s.crate(), 24, "1", "5")),
        "lines[0].unitId");
    assertEquals(before, stored(s));
    createOrder(order(s.supplier(), byTheKilo))
        .then()
        .statusCode(201)
        .body("lines.productName", contains("Flour"))
        .body("lines.unitName", contains("Kilo"));
  }

  // P3: what is stored is answered, and the 200 says so
  @Test
  @TestSecurity(
      user = "po-replay",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-replay")})
  void theSameKeyAgainAnswersWithTheOnePurchaseOrderWhateverItThenSays() throws SQLException {
    var s = shop("po-replay");
    var body = order(s.supplier(), s.tenSacks());
    var made = createOrder(body).then().statusCode(201).extract().jsonPath().getMap("$");
    var before = stored(s);
    clock.pin(AT.plusSeconds(60));
    var hundred =
        with(body, "lines", List.of(with(s.tenSacks(), "quantity", new BigDecimal("100"))));
    for (var again : List.of(body, hundred, with(body, "supplierId", Long.MAX_VALUE))) {
      var replayed = createOrder(again).then().statusCode(200).extract().jsonPath();
      assertEquals(made.get("id"), replayed.get("id"));
      amounts("10", replayed.getList("lines.quantity", BigDecimal.class));
      amounts("12505", List.of(replayed.getObject("total", BigDecimal.class)));
    }
    assertEquals(before, stored(s));
    createOrder(order(s.supplier(), s.tenSacks())).then().statusCode(201).body("number", is(2));
  }

  // P3
  @Test
  @TestSecurity(
      user = "po-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-key")})
  void aPurchaseOrderNeedsAKeyOfItsOwn() throws SQLException {
    var s = shop("po-key");
    var good = order(s.supplier(), s.tenSacks());
    var before = stored(s);
    refused(without(good, "idempotencyKey"), "idempotencyKey");
    refused(with(good, "idempotencyKey", "not-a-key"), "idempotencyKey");
    assertEquals(before, stored(s));
  }

  // P4
  @Test
  @TestSecurity(
      user = "po-numbers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-numbers")})
  void numbersRunFromOneInEachBusinessAndARefusedOneUsesNone() throws SQLException {
    var s = shop("po-numbers");
    try (Connection c = source.getConnection()) {
      var other = StockShop.make(c, "po-numbers-other-" + java.util.UUID.randomUUID());
      long supplier = PurchaseFixtures.supplier(c, other.tenant(), "Acme");
      for (int i = 0; i < 3; i++)
        PurchaseFixtures.order(c, other.tenant(), supplier, other.small(), "ordered");
    }
    for (int number : new int[] {1, 2, 3}) {
      refused(order(s.supplier(), with(s.tenSacks(), "quantity", 0)), "lines[0].quantity");
      createOrder(order(s.supplier(), s.tenSacks()))
          .then()
          .statusCode(201)
          .body("number", is(number));
    }
  }

  // G1
  @Test
  @TestSecurity(
      user = "po-read",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-read")})
  void aDraftIsReadWholeWithTheSuppliersNameOfNow() throws SQLException {
    var s = shop("po-read");
    var body =
        with(
            with(
                order(
                    s.supplier(), s.tenSacks(), line(s.shop().small(), s.crate(), 24, "3", "2000")),
                "expectedOn",
                "2027-01-12"),
            "note",
            "Before noon");
    var made = createOrder(body).then().statusCode(201).extract().jsonPath();
    long id = made.getLong("id");
    var read = readOrder(id).then().statusCode(200).body("lines.size()", is(2)).extract().jsonPath();
    assertEquals(made.getMap("$").keySet(), read.getMap("$").keySet());
    for (String field :
        List.of("id", "number", "status", "revision", "supplierName", "expectedOn", "note", "createdAt"))
      assertEquals(made.<Object>get(field), read.get(field), field);
    for (String field : List.of("id", "variantId", "productName", "variantLabel", "unitName"))
      assertEquals(made.getList("lines." + field), read.getList("lines." + field), field);
    amounts("10 3", read.getList("lines.quantity", BigDecimal.class));
    amounts("250 72", read.getList("lines.baseQuantity", BigDecimal.class));
    amounts("18505", List.of(read.getObject("total", BigDecimal.class)));
    PurchaseApi.saveSupplier(s.supplier(), PurchaseApi.supplier("Acme Mills"))
        .then()
        .statusCode(200);
    readOrder(id).then().statusCode(200).body("supplierName", is("Acme Mills"));
    readOrder(Long.MAX_VALUE).then().statusCode(404).body("detail", is("Not found"));
  }

  // P6
  @Test
  @TestSecurity(
      user = "po-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-saved")})
  void aDraftIsReplacedWholeAndCapturedAgain() throws SQLException {
    var s = shop("po-saved");
    var body =
        with(
            with(order(s.supplier(), s.tenSacks()), "expectedOn", "2027-01-12"), "note", "First");
    long id = orderId(body);
    long bayan;
    try (Connection c = source.getConnection()) {
      bayan = PurchaseFixtures.supplier(c, s.tenant(), "Bayan");
    }
    sql("UPDATE product SET name = 'Harina' WHERE id = ?", s.flour().product());
    clock.pin(AT.plusSeconds(3600));
    Map<String, Object> second =
        new java.util.LinkedHashMap<>(
            order(
                bayan,
                line(s.shop().small(), s.crate(), 24, "3", "2000"),
                line(s.flour().variant(), s.sack(), 25, "12", "1000")));
    second.remove("idempotencyKey");
    var saved =
        saveOrder(id, second)
            .then()
            .statusCode(200)
            .body("number", is(1))
            .body("status", is("draft"))
            .body("revision", is(2))
            .body("supplierId", is((int) bayan))
            .body("supplierName", is("Bayan"))
            .body("expectedOn", nullValue())
            .body("note", is(""))
            .body("createdAt", is("2027-01-05T02:00:00Z"))
            .body("lines.productName", contains("Tocino", "Harina"))
            .body("lines.variantLabel", contains("250 g", ""))
            .body("lines.unitName", contains("Case", "Sack"))
            .extract()
            .jsonPath();
    amounts("18000", List.of(saved.getObject("total", BigDecimal.class)));
    amounts("72 300", saved.getList("lines.baseQuantity", BigDecimal.class));
    readOrder(id).then().body("revision", is(2)).body("lines.size()", is(2));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("purchase_order_created", "purchase_order_updated"),
          AuditRows.actions(c, s.tenant()));
    }
    PurchaseApi.placeOrder(id, 1)
        .then()
        .statusCode(409)
        .body("detail", is("This draft was changed: check it before ordering"));
    PurchaseApi.placeOrder(id, 2).then().statusCode(200).body("supplierName", is("Bayan"));
  }

  // P6
  @Test
  @TestSecurity(
      user = "po-save-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-save-refused")})
  void aDraftKeepsWhatItHadWhenASaveOfItIsRefused() throws SQLException {
    var s = shop("po-save-refused");
    var body = order(s.supplier(), s.tenSacks());
    long id = orderId(body);
    var before = stored(s);
    var refusals =
        Map.of(
            "supplierId", without(body, "supplierId"),
            "expectedOn", with(body, "expectedOn", "2029-01-06"),
            "note", with(body, "note", "x".repeat(201)),
            "lines", with(body, "lines", List.of()),
            "lines[0].quantity",
                with(body, "lines", List.of(with(s.tenSacks(), "quantity", 0))),
            "lines[1].variantId", with(body, "lines", List.of(s.tenSacks(), s.tenSacks())));
    for (var each : refusals.entrySet())
      refused(saveOrder(id, each.getValue()), each.getValue(), each.getKey());
    saveOrder(id, with(body, "supplierId", Long.MAX_VALUE)).then().statusCode(404);
    saveOrder(Long.MAX_VALUE, body).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, stored(s));
    // Sent twice it stores the same draft.
    for (int revision : new int[] {2, 3})
      saveOrder(id, body)
          .then()
          .statusCode(200)
          .body("revision", is(revision))
          .body("lines.size()", is(1));
  }

  // P6
  @Test
  @TestSecurity(
      user = "po-save-late",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-save-late")})
  void onlyADraftIsSaved() throws SQLException {
    var s = shop("po-save-late");
    long ordered = PurchaseApi.orderedId(order(s.supplier(), s.tenSacks()));
    long closed = PurchaseApi.orderedId(order(s.supplier(), s.tenSacks()));
    PurchaseApi.closeOrder(closed).then().statusCode(200);
    long cancelled = orderId(order(s.supplier(), s.tenSacks()));
    PurchaseApi.cancelOrder(cancelled).then().statusCode(200);
    var before = stored(s);
    var late = Map.of(ordered, "ordered", closed, "closed", cancelled, "cancelled");
    for (var each : late.entrySet())
      saveOrder(each.getKey(), order(s.supplier(), s.tenSacks()))
          .then()
          .statusCode(409)
          .body("detail", is("This purchase order is now " + each.getValue()));
    assertEquals(before, stored(s));
  }

  // Plan PI15, A-N1
  @Test
  @TestSecurity(
      user = "po-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "po-branch")})
  void aPurchaseOrderIsAtTheBranchItWasMadeForAndStaysThere() throws SQLException {
    var s = shop("po-branch");
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
    }
    long none = orderId(order(s.supplier(), s.tenSacks()));
    long atMain = orderId(with(order(s.supplier(), s.tenSacks()), "branchId", main));
    var body = order(s.supplier(), s.tenSacks());
    long atCebu = orderId(with(body, "branchId", cebu));
    saveOrder(atCebu, with(PurchaseApi.without(body, "idempotencyKey"), "branchId", main))
        .then()
        .statusCode(200)
        .body("revision", is(2));
    try (Connection c = source.getConnection()) {
      assertEquals(main, BranchFixtures.branchOf(c, "purchase_order", none));
      assertEquals(main, BranchFixtures.branchOf(c, "purchase_order", atMain));
      assertEquals(cebu, BranchFixtures.branchOf(c, "purchase_order", atCebu));
    }
  }
}
