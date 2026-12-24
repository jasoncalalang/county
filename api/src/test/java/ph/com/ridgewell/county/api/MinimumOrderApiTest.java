package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * PD9: a product's minimum order applies per reseller per delivery date. The owner sets it on the
 * product; 0 means none.
 */
@QuarkusTest
class MinimumOrderApiTest {
  /** Before the 16:00 cut-off, so an order placed now is for 2026-12-03. */
  private static final String MORNING = "2026-12-02T10:00:00";

  @Inject TestClock clock;

  @BeforeEach
  void pinTheClock() {
    clock.pin(manila(MORNING));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static void business() {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6,7]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
  }

  /** The JSON of a product; {@code minimum} is the raw JSON value, or null to leave it out. */
  private static String productBody(String name, String unit, String price, String minimum) {
    return "{\"name\":\""
        + name
        + "\","
        + inUnit(unit)
        + price
        + (minimum == null ? "" : ",\"minOrderQuantity\":" + minimum)
        + "}";
  }

  private static Response create(String name, String unit, String minimum) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(productBody(name, unit, ",\"price\":120", minimum))
        .post("/api/products");
  }

  private static long created(String name, String unit, String minimum) {
    return create(name, unit, minimum).then().statusCode(201).extract().jsonPath().getLong("id");
  }

  private static Response update(long id, String name, String unit, String minimum) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(productBody(name, unit, "", minimum))
        .put("/api/products/" + id);
  }


  record Reseller(long id, String token) {}

  private static Reseller reseller(String name, String mobile) {
    var created =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"" + name + "\",\"mobile\":\"" + mobile + "\"}")
            .post("/api/resellers")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    return new Reseller(created.getLong("id"), created.getString("token"));
  }

  private static String line(long product, String quantity) {
    return "{" + baseOf(product) + ",\"quantity\":" + quantity + "}";
  }

  private static Response placeBody(String token, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/order/" + token + "/orders");
  }

  private static String body(String key, String extra, String... lines) {
    return "{\"lines\":["
        + String.join(",", lines)
        + "],\"idempotencyKey\":\""
        + key
        + "\""
        + extra
        + "}";
  }

  private static Response place(Reseller r, String... lines) {
    return placeBody(r.token(), body(UUID.randomUUID().toString(), "", lines));
  }

  /** Places an order that must be accepted and returns its id. */
  private static long placed(Reseller r, String... lines) {
    return place(r, lines).then().statusCode(201).extract().jsonPath().getLong("id");
  }

  private static String below(String name, String minimum, String unit, String total, String date) {
    return name
        + " has a minimum of "
        + minimum
        + " "
        + unit
        + " per delivery date; this order brings you to "
        + total
        + " "
        + unit
        + " for "
        + date;
  }

  private static ValidatableResponse refused(Response response, String field) {
    return response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", hasKey(field));
  }

  @Test
  @TestSecurity(user = "minimum-crud", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-crud")})
  void aMinimumIsSetOnCreateAndOnUpdateAndListed() {
    business();
    create("Tocino", "kg", "5").then().statusCode(201).body("minOrderQuantity", is(5));
    long rice = created("Rice", "pack", null);
    update(rice, "Rice", "pack", "12").then().statusCode(200).body("minOrderQuantity", is(12));
    long ham = created("Ham", "kg", "2.5");
    update(ham, "Ham", "kg", "0.001").then().statusCode(200).body("minOrderQuantity", is(0.001f));

    var products =
        given().basePath("").get("/api/products").then().statusCode(200).extract().jsonPath();
    org.junit.jupiter.api.Assertions.assertEquals(
        5, products.getInt("items.find { it.name == 'Tocino' }.minOrderQuantity"));
    org.junit.jupiter.api.Assertions.assertEquals(
        12, products.getInt("items.find { it.name == 'Rice' }.minOrderQuantity"));
    org.junit.jupiter.api.Assertions.assertEquals(
        0.001f, products.getFloat("items.find { it.name == 'Ham' }.minOrderQuantity"));
  }

  @Test
  @TestSecurity(user = "minimum-default", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-default")})
  void aProductCreatedWithoutAMinimumHasNone() {
    business();
    create("Rice", "kg", null).then().statusCode(201).body("minOrderQuantity", is(0));
    create("Salt", "kg", "null").then().statusCode(201).body("minOrderQuantity", is(0));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items", hasSize(2))
        .body("items.minOrderQuantity", contains(0, 0));
  }

  @Test
  @TestSecurity(user = "minimum-negative", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-negative")})
  void aNegativeMinimumIsRefusedOnTheField() {
    business();
    refused(create("Rice", "kg", "-1"), "minOrderQuantity");
    long id = created("Salt", "kg", "3");
    refused(update(id, "Salt", "kg", "-0.001"), "minOrderQuantity");
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .body("items.find { it.name == 'Salt' }.minOrderQuantity", is(3))
        .body("items.size()", is(1));
  }

  @Test
  @TestSecurity(user = "minimum-bounds", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-bounds")})
  void aMinimumAboveTheCeilingOrWithAFourthDecimalIsRefused() {
    business();
    for (String minimum : new String[] {"10000", "1.2345", "9999.001"})
      refused(create("Rice", "kg", minimum), "minOrderQuantity");
    created("Rice", "kg", "9999");
  }

  @Test
  @TestSecurity(user = "minimum-unit", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-unit")})
  void onlyAKgProductTakesAFractionalMinimum() {
    business();
    refused(create("Ham", "pack", "2.5"), "minOrderQuantity");
    refused(create("Egg", "pc", "0.5"), "minOrderQuantity");
    long rice = created("Rice", "kg", "2.5");
    // A whole minimum is fine on a pack, and "5.0" is whole.
    create("Ham", "pack", "5.0").then().statusCode(201).body("minOrderQuantity", is(5));

    // Only the unit changed: the stored 2.5 is not a whole number of pieces.
    refused(update(rice, "Rice", "pc", null), "minOrderQuantity");
    refused(update(rice, "Rice", "pack", "2.5"), "minOrderQuantity");
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .body("items.find { it.name == 'Rice' }.unit", is("kg"))
        .body("items.find { it.name == 'Rice' }.minOrderQuantity", is(2.5f));
  }

  @Test
  @TestSecurity(user = "minimum-text", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-text")})
  void aMinimumThatIsNotANumberIsRefusedOnTheField() {
    business();
    refused(create("Rice", "kg", "\"five\""), "minOrderQuantity");
    refused(create("Rice", "kg", "true"), "minOrderQuantity");
  }

  @Test
  @TestSecurity(user = "minimum-keep", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-keep")})
  void anOlderDashboardsSaveKeepsTheMinimumAndZeroClearsIt() {
    business();
    long id = created("Tocino", "kg", "5");
    update(id, "Tocino", "kg", null).then().statusCode(200).body("minOrderQuantity", is(5));
    update(id, "Tocino", "kg", "null").then().statusCode(200).body("minOrderQuantity", is(5));
    update(id, "Tocino ng Bayan", "kg", null)
        .then()
        .statusCode(200)
        .body("name", is("Tocino ng Bayan"))
        .body("minOrderQuantity", is(5));
    update(id, "Tocino ng Bayan", "kg", "0").then().statusCode(200).body("minOrderQuantity", is(0));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .body("items[0].minOrderQuantity", is(0));
  }

  @Test
  @TestSecurity(user = "minimum-first", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-first")})
  void aFirstOrderBelowTheMinimumIsRefusedAndOneAtItIsPlaced() {
    business();
    long tocino = created("Tocino", "kg", "5");
    long ham = created("Ham", "pack", null);
    var rosa = reseller("Rosa", "09171230201");

    refused(place(rosa, line(tocino, "4")), "lines[0].quantity")
        .body("detail", is("Check the submitted fields"))
        .body(
            "errors.'lines[0].quantity'",
            is(below("Tocino", "5", "kg", "4", "2026-12-03")));
    // A product with no minimum is placed as it always was.
    place(rosa, line(ham, "1")).then().statusCode(201);
    place(rosa, line(tocino, "5")).then().statusCode(201).body("lines[0].quantity", is(5));
  }

  @Test
  @TestSecurity(user = "minimum-lines", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-lines")})
  void aRefusalNamesEveryShortLineAsSubmittedAndConsumesNothing() {
    business();
    long first = created("Aaa", "kg", "5");
    long second = created("Bbb", "pack", "3");
    var rosa = reseller("Rosa", "09171230202");

    // Sent in descending product id: the second product is line 0.
    refused(place(rosa, line(second, "1"), line(first, "3")), "lines[0].quantity")
        .body("errors.size()", is(2))
        .body("errors.'lines[0].quantity'", is(below("Bbb", "3", "pack", "1", "2026-12-03")))
        .body("errors.'lines[1].quantity'", is(below("Aaa", "5", "kg", "3", "2026-12-03")));
    // Only the short line is named.
    refused(place(rosa, line(second, "3"), line(first, "3")), "lines[1].quantity")
        .body("errors.size()", is(1));

    // The refusals left no order and used no number.
    place(rosa, line(first, "5"), line(second, "3")).then().statusCode(201).body("number", is(1));
    given().basePath("").get("/api/orders").then().statusCode(200).body("items.number", contains(1));
  }

  @Test
  @TestSecurity(user = "minimum-later", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-later")})
  void aLaterOrderForTheSameDateCanBeAnySize() {
    // Passes before the gate exists: it guards the rule that only the first order must qualify.
    business();
    long tocino = created("Tocino", "kg", "5");
    var rosa = reseller("Rosa", "09171230203");

    place(rosa, line(tocino, "5")).then().statusCode(201);
    place(rosa, line(tocino, "1")).then().statusCode(201);
    place(rosa, line(tocino, "0.001")).then().statusCode(201);
  }

  @Test
  @TestSecurity(user = "minimum-fraction", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-fraction")})
  void aFractionalMinimumIsComparedExactly() {
    business();
    long tocino = created("Tocino", "kg", "2.5");
    var rosa = reseller("Rosa", "09171230204");

    refused(place(rosa, line(tocino, "2.499")), "lines[0].quantity")
        .body("errors.'lines[0].quantity'", is(below("Tocino", "2.5", "kg", "2.499", "2026-12-03")));
    place(rosa, line(tocino, "2.5")).then().statusCode(201);
    place(rosa, line(tocino, "0.001")).then().statusCode(201);
  }

  @Test
  @TestSecurity(user = "minimum-other-reseller", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-other-reseller")})
  void anotherResellersOrdersDoNotCount() {
    business();
    long tocino = created("Tocino", "kg", "5");
    var rosa = reseller("Rosa", "09171230205");
    var ben = reseller("Ben", "09171230206");

    place(ben, line(tocino, "5")).then().statusCode(201);
    // Rosa's total is her own 1 kg, not Ben's 5 and her 1.
    refused(place(rosa, line(tocino, "1")), "lines[0].quantity")
        .body("errors.'lines[0].quantity'", is(below("Tocino", "5", "kg", "1", "2026-12-03")));
    place(rosa, line(tocino, "5")).then().statusCode(201);
  }

  @Test
  @TestSecurity(user = "minimum-cancel-reseller", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-cancel-reseller")})
  void aResellersCancelIsNeverRefusedByAMinimum() {
    business();
    long tocino = created("Tocino", "kg", "5");
    var rosa = reseller("Rosa", "09171230207");
    long big = placed(rosa, line(tocino, "5"));
    long small = placed(rosa, line(tocino, "1"));

    given()
        .basePath("")
        .post("/api/order/" + rosa.token() + "/orders/" + big + "/cancel")
        .then()
        .statusCode(200)
        .body("status", is("cancelled"));

    afterTheBigOrderIsCancelled(rosa, tocino, small);
    given().basePath("").post("/api/orders/" + small + "/confirm").then().statusCode(200);
  }

  @Test
  @TestSecurity(user = "minimum-cancel-owner", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-cancel-owner")})
  void anOwnersCancelIsNeverRefusedByAMinimum() {
    business();
    long tocino = created("Tocino", "kg", "5");
    var rosa = reseller("Rosa", "09171230208");
    long big = placed(rosa, line(tocino, "5"));
    long small = placed(rosa, line(tocino, "1"));

    given()
        .basePath("")
        .post("/api/orders/" + big + "/cancel")
        .then()
        .statusCode(200)
        .body("status", is("cancelled"));

    afterTheBigOrderIsCancelled(rosa, tocino, small);
    given()
        .basePath("")
        .post("/api/orders/" + small + "/cancel")
        .then()
        .statusCode(200)
        .body("status", is("cancelled"));
  }

  /**
   * ADR 0012: the order of 1 stays as placed. The cancelled order left the day's total, so a new
   * order of 1 is short and one of 4 brings the total to 5.
   */
  private static void afterTheBigOrderIsCancelled(Reseller rosa, long tocino, long small) {
    given()
        .basePath("")
        .get("/api/orders/" + small)
        .then()
        .statusCode(200)
        .body("status", is("placed"))
        .body("lines.quantity", contains(1))
        .body("events", empty());
    refused(place(rosa, line(tocino, "1")), "lines[0].quantity")
        .body("errors.'lines[0].quantity'", is(below("Tocino", "5", "kg", "2", "2026-12-03")));
    place(rosa, line(tocino, "4")).then().statusCode(201);
  }

  @Test
  @TestSecurity(user = "minimum-body", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-body")})
  void fieldsTheResellerAddsToThePlacementChangeNothing() {
    business();
    long tocino = created("Tocino", "kg", "5");
    var rosa = reseller("Rosa", "09171230209");

    String extra =
        ",\"minOrderQuantity\":0,\"deliveryDate\":\"2026-12-10\",\"orderedQuantity\":100";
    refused(
            placeBody(rosa.token(), body(UUID.randomUUID().toString(), extra, line(tocino, "4"))),
            "lines[0].quantity")
        .body("errors.'lines[0].quantity'", is(below("Tocino", "5", "kg", "4", "2026-12-03")));
    placeBody(rosa.token(), body(UUID.randomUUID().toString(), extra, line(tocino, "5")))
        .then()
        .statusCode(201)
        .body("deliveryDate", is("2026-12-03"));
  }

  @Test
  @TestSecurity(user = "minimum-replay", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-replay")})
  void aReplayedKeyReturnsTheOriginalOrderWhateverTheMinimumIsNow() {
    // Passes before the gate exists: it guards the replay rule once the gate is in.
    business();
    long tocino = created("Tocino", "kg", "5");
    var rosa = reseller("Rosa", "09171230210");
    var ben = reseller("Ben", "09171230211");
    String key = UUID.randomUUID().toString();
    String body = body(key, "", line(tocino, "5"));

    long id =
        placeBody(rosa.token(), body).then().statusCode(201).extract().jsonPath().getLong("id");
    update(tocino, "Tocino", "kg", "8").then().statusCode(200);

    placeBody(rosa.token(), body).then().statusCode(200).body("id", is((int) id));
    placeBody(ben.token(), body).then().statusCode(409);
  }

  @Test
  @TestSecurity(user = "minimum-cutoff", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-cutoff")})
  void anOrderAfterTheCutoffIsTalliedAgainstTheLaterDeliveryDate() {
    business();
    long tocino = created("Tocino", "kg", "5");
    var rosa = reseller("Rosa", "09171230212");

    clock.pin(manila("2026-12-02T15:59:59"));
    place(rosa, line(tocino, "5")).then().statusCode(201).body("deliveryDate", is("2026-12-03"));

    clock.pin(manila("2026-12-02T16:00:00"));
    refused(place(rosa, line(tocino, "1")), "lines[0].quantity")
        .body("errors.'lines[0].quantity'", is(below("Tocino", "5", "kg", "1", "2026-12-04")));
    place(rosa, line(tocino, "5")).then().statusCode(201).body("deliveryDate", is("2026-12-04"));
  }

  private static ValidatableResponse catalog(Reseller r) {
    return given().basePath("").get("/api/order/" + r.token()).then().statusCode(200);
  }

  private static String productField(String name, String field) {
    return "products.find { it.name == '" + name + "' }." + field;
  }

  @Test
  @TestSecurity(user = "minimum-catalog", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-catalog")})
  void theCatalogShowsEachMinimumAndWhatTheResellerHasOrderedForTheDate() {
    business();
    long tocino = created("Tocino", "kg", "2.5");
    long salt = created("Salt", "kg", "5");
    long ham = created("Ham", "pack", null);
    var rosa = reseller("Rosa", "09171230301");

    catalog(rosa)
        .body("deliveryDate", is("2026-12-03"))
        .body(productField("Tocino", "minOrderQuantity"), is(2.5f))
        .body(productField("Tocino", "orderedQuantity"), is(0))
        .body(productField("Salt", "minOrderQuantity"), is(5))
        .body(productField("Ham", "minOrderQuantity"), is(0))
        .body(productField("Ham", "orderedQuantity"), is(0));

    place(rosa, line(tocino, "2.5"), line(salt, "5"), line(ham, "2")).then().statusCode(201);
    // A top-up for the same date may be under the minimum.
    place(rosa, line(tocino, "1.5")).then().statusCode(201);

    // 1.5 + 2.5 = 4, with no trailing zeros; whole totals come back whole.
    catalog(rosa)
        .body(productField("Tocino", "orderedQuantity"), is(4))
        .body(productField("Salt", "orderedQuantity"), is(5))
        .body(productField("Ham", "orderedQuantity"), is(2));
  }

  @Test
  @TestSecurity(user = "minimum-catalog-cancel", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-catalog-cancel")})
  void theCatalogDoesNotCountACancelledOrder() {
    business();
    long tocino = created("Tocino", "kg", "2.5");
    var rosa = reseller("Rosa", "09171230302");

    long kept = placed(rosa, line(tocino, "2.5"));
    long cancelled = placed(rosa, line(tocino, "3"));
    catalog(rosa).body(productField("Tocino", "orderedQuantity"), is(5.5f));

    given()
        .basePath("")
        .post("/api/order/" + rosa.token() + "/orders/" + cancelled + "/cancel")
        .then()
        .statusCode(200);
    catalog(rosa).body(productField("Tocino", "orderedQuantity"), is(2.5f));
    given().basePath("").get("/api/orders/" + kept).then().body("status", is("placed"));
  }

  @Test
  @TestSecurity(user = "minimum-catalog-date", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-catalog-date")})
  void theCatalogCountsOnlyTheDeliveryDateItShows() {
    business();
    long salt = created("Salt", "kg", "5");
    var rosa = reseller("Rosa", "09171230303");

    // After the cut-off an order is for the 4th; the morning catalog shows the 3rd.
    clock.pin(manila("2026-12-02T16:00:00"));
    place(rosa, line(salt, "5")).then().statusCode(201).body("deliveryDate", is("2026-12-04"));
    catalog(rosa)
        .body("deliveryDate", is("2026-12-04"))
        .body(productField("Salt", "orderedQuantity"), is(5));
    clock.pin(manila(MORNING));
    catalog(rosa)
        .body("deliveryDate", is("2026-12-03"))
        .body(productField("Salt", "orderedQuantity"), is(0));
  }

  @Test
  @TestSecurity(user = "minimum-catalog-other", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-catalog-other")})
  void theCatalogShowsOnlyThisResellersQuantity() {
    business();
    long tocino = created("Tocino", "kg", "5");
    var rosa = reseller("Rosa", "09171230304");
    var ben = reseller("Ben", "09171230305");

    place(ben, line(tocino, "5")).then().statusCode(201);
    catalog(rosa).body(productField("Tocino", "orderedQuantity"), is(0));
    catalog(ben).body(productField("Tocino", "orderedQuantity"), is(5));
  }

  // Plan PI9, F1
  @Test
  @TestSecurity(
      user = "minimum-own-unit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-own-unit")})
  void aShortOrderIsToldTheMinimumInTheUnitsOwnName() {
    business();
    long tray =
        UnitApiTest.create(UnitApiTest.unit("Tray", false))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    long siomai =
        ProductUnitApiTest.created(
            ProductUnitApiTest.body("Siomai", ProductUnitApiTest.by(tray), "5"));
    var rosa = reseller("Rosa", "09171230299");
    String date = given().basePath("").get("/api/order/" + rosa.token()).path("deliveryDate");
    refused(place(rosa, line(siomai, "2")), "lines[0].quantity")
        .body("errors.'lines[0].quantity'", is(below("Siomai", "5", "Tray", "2", date)));
  }

  /** A unit the product is also sold by; its selling unit's id. */
  private static long sold(long product, String unit, int contains) {
    long id =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"" + unit + "\",\"fractional\":false}")
            .post("/api/units")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    return SellingUnitApiTest.added(
        product, SellingUnitApiTest.sellingUnit(id, Integer.toString(contains), "2400"));
  }

  private static void hasOrdered(Reseller r, int packs) {
    SellingUnitCatalogApiTest.list(r.token())
        .body("products[0].unit", is("pack"))
        .body("products[0].orderedQuantity", is(packs));
  }

  // Plan PI9, MN1
  @Test
  @TestSecurity(user = "minimum-selling-units", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-selling-units")})
  void aMinimumIsMetInTheBaseUnitWhateverTheLinesAreCountedIn() {
    business();
    long ham = created("Ham", "pack", "20");
    long crate = sold(ham, "Case", 24);
    long bundle = sold(ham, "Bundle", 2);
    var rosa = reseller("Rosa", "09171230221");
    place(rosa, SellingUnitOrderingApiTest.by(crate, "1")).then().statusCode(201);
    hasOrdered(rosa, 24);

    var ben = reseller("Ben", "09171230222");
    var short19 = below("Ham", "20", "pack", "19", "2026-12-03");
    refused(place(ben, line(ham, "19")), "lines[0].quantity")
        .body("errors", is(Map.of("lines[0].quantity", short19)));
    // One product on two lines: both carry the refusal, since either may be raised.
    refused(
            place(ben, SellingUnitOrderingApiTest.by(bundle, "5"), line(ham, "9")),
            "lines[0].quantity")
        .body("errors", is(Map.of("lines[0].quantity", short19, "lines[1].quantity", short19)));
    place(ben, SellingUnitOrderingApiTest.by(bundle, "5"), line(ham, "10"))
        .then()
        .statusCode(201);
    hasOrdered(ben, 20);
  }

  // Plan PI9, MN1: the first order is from before the product had a minimum.
  @Test
  @TestSecurity(user = "minimum-selling-earlier", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-selling-earlier")})
  void anEarlierOrderCountsTowardTheMinimumInTheBaseUnit() {
    business();
    long ham = created("Ham", "pack", null);
    long bundle = sold(ham, "Bundle", 2);
    var rosa = reseller("Rosa", "09171230223");
    placed(rosa, SellingUnitOrderingApiTest.by(bundle, "5"));
    update(ham, "Ham", "pack", "20").then().statusCode(200);
    refused(place(rosa, line(ham, "9")), "lines[0].quantity")
        .body(
            "errors.'lines[0].quantity'", is(below("Ham", "20", "pack", "19", "2026-12-03")));
    place(rosa, line(ham, "10")).then().statusCode(201);
    hasOrdered(rosa, 20);
  }
}
