package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.SellingUnitCatalogApiTest.list;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** A product's minimum is of the product: its variants count together (plan PI10, N1 to N3). */
@QuarkusTest
class VariantMinimumApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  /** Before the 16:00 cut-off, so an order placed now is for 2026-12-03. */
  @BeforeEach
  void pinTheClock() {
    clock.pin(manila("2026-12-02T10:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private SizeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SizeShop.make(c, subject);
    }
  }

  private void minimum(SizeShop s, int packs) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product SET min_order_quantity = ? WHERE id = ?", packs, s.ham());
    }
  }

  private static String under(int minimum, int brought) {
    return "Hamonado has a minimum of "
        + minimum
        + " pack per delivery date; this order brings you to "
        + brought
        + " pack for 2026-12-03";
  }

  private static void refused(Response response, Map<String, String> errors) {
    response.then().statusCode(422).body("errors", is(errors));
  }

  // N1
  @Test
  void variantsMeetTheProductsMinimumTogetherAndEachOfTheirLinesNamesItsTotal()
      throws SQLException {
    SizeShop s = shop("variant-minimum");
    minimum(s, 20);
    String rice = by(s.kg(), "1");
    refused(
        place(s.ben(), by(s.smallPack(), "12"), by(s.largePack(), "7"), rice),
        Map.of("lines[0].quantity", under(20, 19), "lines[1].quantity", under(20, 19)));
    place(s.ben(), by(s.smallPack(), "12"), by(s.largePack(), "8"), rice).then().statusCode(201);
  }

  // N2
  @Test
  void anEarlierOrderOfOneVariantAndACaseOfAnotherMeetTheMinimumTogether() throws SQLException {
    SizeShop s = shop("variant-minimum-earlier");
    long crate;
    try (Connection c = source.getConnection()) {
      crate = SellingUnitFixtures.sold(c, s.large(), s.crate(), 24, "5000");
    }
    place(s.ben(), by(s.smallPack(), "10")).then().statusCode(201);
    minimum(s, 34);
    refused(
        place(s.ben(), by(s.largePack(), "23")), Map.of("lines[0].quantity", under(34, 33)));
    place(s.ben(), by(crate, "1")).then().statusCode(201);
  }

  // N3
  @Test
  void whatWasOrderedOfAVariantRetiredSinceStillCounts() throws SQLException {
    SizeShop s = shop("variant-minimum-retired");
    place(s.ben(), by(s.smallPack(), "10"), by(s.largePack(), "1")).then().statusCode(201);
    minimum(s, 20);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.small());
    }
    list(s.ben())
        .body("products.orderedQuantity", contains(11, 0))
        .body("products.minOrderQuantity", contains(20, 0));
    refused(
        place(s.ben(), by(s.largePack(), "8")), Map.of("lines[0].quantity", under(20, 19)));
    place(s.ben(), by(s.largePack(), "9")).then().statusCode(201);
    list(s.ben()).body("products.orderedQuantity", contains(20, 0));
  }
}
