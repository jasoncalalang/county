package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.hasEntry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.addTo;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.sellingUnit;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;
import static ph.com.ridgewell.county.api.VariantApiTest.create;
import static ph.com.ridgewell.county.api.VariantApiTest.newVariant;
import static ph.com.ridgewell.county.api.VariantApiTest.save;
import static ph.com.ridgewell.county.api.VariantApiTest.variant;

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
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Changes to one product's variants at once (plan PI10, C1 to C3, C5, C6): its lock guards them. */
@QuarkusTest
class VariantConcurrencyTest {
  /** The lock a service takes to write the row; a foreign key's check of it does not wait. */
  private static final String PRODUCT = "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE";

  @Inject AgroalDataSource source;

  private SizeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SizeShop.make(c, subject);
    }
  }

  /** The status of a request that had to wait while another transaction held the product. */
  private int afterTheProduct(long product, Supplier<Response> request) throws Exception {
    return BlockedRequest.whileHeld(
            source, holder -> TestSql.rows(holder, PRODUCT, product), true, request)
        .statusCode();
  }

  // C1
  @Test
  @TestSecurity(
      user = "variant-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-waits")})
  void everyChangeOfAVariantWaitsForItsProduct() throws Exception {
    SizeShop s = shop("variant-waits");
    assertEquals(201, afterTheProduct(s.ham(), () -> create(s.ham(), newVariant("1 kg", "430"))));
    assertEquals(
        200, afterTheProduct(s.ham(), () -> save(s.ham(), s.large(), variant("Half kilo", true))));
    assertEquals(
        201,
        afterTheProduct(
            s.ham(), () -> addTo(s.ham(), s.large(), sellingUnit(s.crate(), "12", "2500"))));
  }

  /** The statuses of two requests that both waited while another transaction held the product. */
  private List<Integer> atOnce(long product, Supplier<Response> one, Supplier<Response> other)
      throws Exception {
    return BlockedRequest.whileHeldByAll(
            source,
            holder -> TestSql.rows(holder, PRODUCT, product),
            true,
            List.of(one, other))
        .stream()
        .map(Response::statusCode)
        .sorted()
        .toList();
  }

  // C2
  @Test
  @TestSecurity(
      user = "variant-last-place",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-last-place")})
  void ofTwoVariantsAddedAtOnceToNineteenOneIsRefused() throws Exception {
    SizeShop s = shop("variant-last-place");
    try (Connection c = source.getConnection()) {
      for (int i = 3; i <= 19; i++) CatalogFixtures.variant(c, s.ham(), "Size " + i, "100");
    }
    assertEquals(
        List.of(201, 409),
        atOnce(
            s.ham(),
            () -> create(s.ham(), newVariant("One", "430")),
            () -> create(s.ham(), newVariant("Other", "440"))));
    try (Connection c = source.getConnection()) {
      assertEquals(
          20,
          TestSql.rows(c, "SELECT id FROM product_variant WHERE product_id = ?", s.ham()).size());
    }
  }

  // C2
  @Test
  @TestSecurity(
      user = "variant-last-unit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-last-unit")})
  void ofTwoSellingUnitsAddedAtOnceToFourOfAVariantOneIsRefused() throws Exception {
    SizeShop s = shop("variant-last-unit");
    long sack;
    try (Connection c = source.getConnection()) {
      sack = UnitFixtures.unit(c, s.tenant(), "Sack", false);
      for (String name : List.of("Tray", "Box", "Bundle"))
        SellingUnitFixtures.sold(
            c, s.large(), UnitFixtures.unit(c, s.tenant(), name, false), 6, "1200");
    }
    assertEquals(
        List.of(201, 409),
        atOnce(
            s.ham(),
            () -> addTo(s.ham(), s.large(), sellingUnit(s.crate(), "12", "2500")),
            () -> addTo(s.ham(), s.large(), sellingUnit(sack, "24", "5000"))));
    try (Connection c = source.getConnection()) {
      assertEquals(5, SellingUnitFixtures.ofVariant(c, s.large()).size());
    }
  }

  // C3
  @Test
  @TestSecurity(
      user = "variant-retire-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-retire-waits")})
  void aVariantIsRetiredAfterThePlacementThatHoldsItsProduct() throws Exception {
    SizeShop s = shop("variant-retire-waits");
    var retired =
        BlockedRequest.whileHeld(
            source,
            // What a placement does: the product is share-locked, then its order is written.
            placing -> {
              TestSql.rows(placing, "SELECT id FROM product WHERE id = ? FOR SHARE", s.ham());
              DiscrepancyFixtures.order(
                  placing,
                  s.base(),
                  s.base().ben(),
                  "placed",
                  new DiscrepancyFixtures.Line(s.ham(), "Hamonado", "pack", "2", "120.00"));
            },
            true,
            () -> save(s.ham(), s.small(), variant("250 g", false)));
    assertEquals(200, retired.statusCode());
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(s.smallPack()),
          TestSql.rows(c, "SELECT selling_unit_id FROM order_line WHERE tenant_id = ?", s.tenant())
              .stream()
              .map(line -> line.get("selling_unit_id"))
              .toList());
    }
    place(s.ben(), by(s.smallPack(), "1"))
        .then()
        .statusCode(422)
        .body("errors", hasEntry("lines[0].sellingUnitId", "Hamonado 250 g is no longer available"));
  }

  /** Another request that holds the ham and changes its 500 g variant, then commits. */
  private static BlockedRequest.Held changingTheLarge(SizeShop s, String set) {
    return holder -> {
      TestSql.rows(holder, PRODUCT, s.ham());
      TestSql.execute(holder, "UPDATE product_variant SET " + set + " WHERE id = ?", s.large());
    };
  }

  /** Refused for the variant that was retired while the request waited, with nothing written. */
  private void refusedAsRetired(SizeShop s, String lines, Response response) throws SQLException {
    response
        .then()
        .statusCode(422)
        .body("errors", hasEntry("lines[0].sellingUnitId", "Hamonado 500 g is no longer available"));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(),
          TestSql.rows(c, "SELECT id FROM " + lines + " WHERE tenant_id = ?", s.tenant()));
    }
  }

  // C6
  @Test
  void aPlacementThatWaitedForARetireIsRefused() throws Exception {
    SizeShop s = shop("variant-retired-first");
    refusedAsRetired(
        s,
        "order_line",
        BlockedRequest.whileHeld(
            source,
            changingTheLarge(s, "active = false"),
            true,
            () -> place(s.ben(), by(s.largePack(), "1"))));
  }

  // C6
  @Test
  @TestSecurity(
      user = "variant-retired-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-retired-quote")})
  void aQuoteThatWaitedForARetireIsRefused() throws Exception {
    SizeShop s = shop("variant-retired-quote");
    refusedAsRetired(
        s,
        "quote_line",
        BlockedRequest.whileHeld(
            source,
            changingTheLarge(s, "active = false"),
            true,
            () -> SellingUnitQuoteApiTest.create(s.base().ben(), by(s.largePack(), "1"))));
  }

  // C6
  @Test
  void aPlacementThatWaitedForARenameStoresTheNewLabel() throws Exception {
    SizeShop s = shop("variant-renamed-first");
    BlockedRequest.whileHeld(
            source,
            changingTheLarge(s, "label = 'Half kilo'"),
            true,
            () -> place(s.ben(), by(s.largePack(), "1")))
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(
          "Half kilo",
          TestSql.one(c, "SELECT variant_label FROM order_line WHERE tenant_id = ?", s.tenant())
              .get("variant_label"));
    }
  }

  // C5
  @Test
  @TestSecurity(
      user = "variant-unit-moves",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-unit-moves")})
  void aVariantAddedWhileTheProductsUnitChangesIsSoldByTheNewUnit() throws Exception {
    SizeShop s = shop("variant-unit-moves");
    long kg;
    try (Connection c = source.getConnection()) {
      kg = UnitFixtures.seeded(c, s.tenant(), "kg");
    }
    var added =
        BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(holder, PRODUCT, s.ham());
              TestSql.execute(holder, "UPDATE product SET unit_id = ? WHERE id = ?", kg, s.ham());
              TestSql.execute(
                  holder,
                  "UPDATE selling_unit SET unit_id = ? WHERE id IN (?, ?)",
                  kg,
                  s.smallPack(),
                  s.largePack());
            },
            true,
            () -> create(s.ham(), newVariant("1 kg", "430")));
    assertEquals(201, added.statusCode());
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("kg 1 120.00 true", "kg 1 220.00 true", "kg 1 430.00 true"),
          SellingUnitFixtures.of(c, s.ham()));
    }
  }
}
