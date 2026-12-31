package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.api.TransferApi.line;
import static ph.com.ridgewell.county.api.TransferApi.lotLine;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/** What a transfer is refused for, with nothing moved at either branch (plan PI15, C-TR3, C-TR4). */
@QuarkusTest
class TransferRefusalApiTest {
  @Inject AgroalDataSource source;

  private static final String TOO_MUCH = "On hand would be above 9999999.999";

  /**
   * A shop with 12 of the small tocino in no lot and 3 in a lot at its first branch, and a lot of 2
   * at Cebu; 7.5 kilos of longganisa, which has no lots, and 9999990 of the large tocino at each.
   */
  private record Two(StockShop shop, long main, long cebu, long lot, long largeLot, long cebuLot) {
    String from(String... lines) {
      return TransferApi.body(main, cebu, UUID.randomUUID(), lines);
    }

    String lots(String... lotLines) {
      return TransferApi.withLots(from(), lotLines);
    }
  }

  private Two two(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      long main = BranchFixtures.first(c, s.tenant());
      long cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.stock(c, main, s.small(), "12");
      BranchFixtures.stock(c, main, s.loose(), "7.5");
      for (long branch : new long[] {main, cebu})
        BranchFixtures.stock(c, branch, s.large(), "9999990");
      StockShop.lots(c, s.tocino());
      return new Two(
          s,
          main,
          cebu,
          StockShop.lotAt(c, BranchFixtures.level(c, main, s.small()), "A1", null, "3"),
          StockShop.lotAt(c, BranchFixtures.level(c, main, s.large()), "B1", null, "8"),
          StockShop.lotAt(c, BranchFixtures.level(c, cebu, s.small()), "C1", null, "2"));
    }
  }

  private List<Object> stored(Two two) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TransferApi.stored(c, two.shop());
    }
  }

  /** Sends each and compares the answers with what each should say; nothing is written. */
  private void refused(Two two, Map<String, String> bodies, Map<String, String> expected)
      throws SQLException {
    var before = stored(two);
    Map<String, String> answered = new LinkedHashMap<>();
    bodies.forEach((name, body) -> answered.put(name, said(TransferApi.send(body))));
    assertEquals(lines(expected), lines(answered));
    assertEquals(before, stored(two));
  }

  private static String lines(Map<String, String> map) {
    return String.join(
        "\n", map.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).toList());
  }

  /** The status with the field and what it says, or with the detail. */
  private static String said(Response answer) {
    if (answer.statusCode() != 422) return answer.statusCode() + " " + answer.path("detail");
    Map<String, String> errors = JsonPath.from(answer.asString()).getMap("errors");
    return "422 " + errors;
  }

  // C-TR3
  @Test
  @TestSecurity(
      user = "transfer-bounds",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-bounds")})
  void eachBadLineIsRefusedOnItsField() throws SQLException {
    var two = two("transfer-bounds");
    var s = two.shop();
    Map<String, String> bodies = new LinkedHashMap<>();
    Map<String, String> expected = new LinkedHashMap<>();
    bodies.put("same branch", TransferApi.body(two.main(), two.main(), UUID.randomUUID(), line(s.small(), "1")));
    expected.put("same branch", "422 {toBranchId=Choose another branch}");
    bodies.put("no line", two.from());
    expected.put("no line", "422 {lines=Add at least one line}");
    bodies.put(
        "51 lines",
        two.from(LongStream.rangeClosed(1, 51).mapToObj(i -> line(i, "1")).toArray(String[]::new)));
    expected.put("51 lines", "422 {lines=Use at most 50 lines}");
    bodies.put(
        "51 lots",
        two.lots(
            LongStream.rangeClosed(1, 51).mapToObj(i -> lotLine(i, "1")).toArray(String[]::new)));
    expected.put("51 lots", "422 {lotLines=Use at most 50 lines}");
    bodies.put(
        "26 of each",
        TransferApi.withLots(
            two.from(
                LongStream.rangeClosed(1, 26).mapToObj(i -> line(i, "1")).toArray(String[]::new)),
            LongStream.rangeClosed(1, 26).mapToObj(i -> lotLine(i, "1")).toArray(String[]::new)));
    expected.put("26 of each", "422 {lines=Use at most 50 lines}");
    bodies.put("variantId 0", two.from(line(0, "1")));
    expected.put("variantId 0", "422 {lines[0].variantId=must be greater than 0}");
    bodies.put("a variant twice", two.from(line(s.small(), "1"), line(s.small(), "2")));
    expected.put(
        "a variant twice", "422 {lines[1].variantId=This item is already on another line}");
    bodies.put("a lot twice", two.lots(lotLine(two.lot(), "1"), lotLine(two.lot(), "1")));
    expected.put("a lot twice", "422 {lotLines[1].lotId=This lot is already on another line}");
    for (var quantity :
        Map.of(
                "0", "Use at least 0.001",
                "-1", "Use at least 0.001",
                "1.2345", "Use up to 3 decimal places",
                "10000000", "Use at most 9999999.999",
                "1e400", "Use at most 9999999.999")
            .entrySet()) {
      bodies.put("line of " + quantity.getKey(), two.from(line(s.loose(), quantity.getKey())));
      expected.put(
          "line of " + quantity.getKey(), "422 {lines[0].quantity=" + quantity.getValue() + "}");
      bodies.put("lot of " + quantity.getKey(), two.lots(lotLine(two.lot(), quantity.getKey())));
      expected.put(
          "lot of " + quantity.getKey(), "422 {lotLines[0].quantity=" + quantity.getValue() + "}");
    }
    bodies.put("half a pack", two.from(line(s.small(), "1.5")));
    expected.put("half a pack", "422 {lines[0].quantity=Use a whole number}");
    bodies.put("past the most", two.from(line(s.small(), "1"), line(s.large(), "10")));
    expected.put("past the most", "422 {lines[1].quantity=" + TOO_MUCH + "}");
    // 9999990 and 5 are within it, and 6 more of a lot are not.
    bodies.put(
        "past the most together",
        TransferApi.withLots(two.from(line(s.large(), "5")), lotLine(two.largeLot(), "6")));
    expected.put("past the most together", "422 {lotLines[0].quantity=" + TOO_MUCH + "}");
    refused(two, bodies, expected);
  }

  // C-TR3
  @Test
  @TestSecurity(
      user = "transfer-fields",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-fields")})
  void whatIsMissingOrTooLongIsRefusedOnItsFieldAndNotRepeated() throws SQLException {
    var two = two("transfer-fields");
    String good =
        TransferApi.withLots(two.from(line(two.shop().small(), "1")), lotLine(two.lot(), "1"));
    Map<String, String> bodies = new LinkedHashMap<>();
    bodies.put("fromBranchId", good.replaceFirst("\"fromBranchId\":\\d+,", ""));
    bodies.put("toBranchId", good.replaceFirst("\"toBranchId\":\\d+,", ""));
    bodies.put("lines", good.replaceFirst("\"lines\":\\[[^]]*],", ""));
    bodies.put("lines[0].variantId", good.replaceFirst("\"variantId\":\\d+,", ""));
    bodies.put("lines[0].quantity", good.replaceFirst("(\"variantId\":\\d+),\"quantity\":1", "$1"));
    bodies.put("lotLines[0].lotId", good.replaceFirst("\"lotId\":\\d+", "\"lotId\":0"));
    bodies.put("lotLines[0].quantity", good.replaceFirst("(\"lotId\":\\d+),\"quantity\":1", "$1"));
    bodies.put(
        "note", good.replaceFirst("\\{", "{\"note\":\"" + "Repeated".repeat(25) + "x\","));
    bodies.put(
        "idempotencyKey", good.replaceFirst("\"idempotencyKey\":\"[^\"]*\"", "\"idempotencyKey\":\"Repeated\""));
    var before = stored(two);
    Map<String, String> expected = new LinkedHashMap<>();
    Map<String, String> answered = new LinkedHashMap<>();
    bodies.forEach(
        (field, body) -> {
          var answer = TransferApi.send(body);
          expected.put(field, "422 [" + field + "]");
          answered.put(
              field,
              answer.statusCode()
                  + (answer.statusCode() == 422
                      ? " " + JsonPath.from(answer.asString()).getMap("errors").keySet()
                      : ""));
          assertFalse(answer.asString().contains("Repeated"), field);
        });
    assertEquals(expected, answered);
    assertEquals(before, stored(two));
    assertEquals(201, TransferApi.send(good).statusCode());
  }

  // C-TR4
  @Test
  @TestSecurity(
      user = "transfer-bucket",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-bucket")})
  void moreThanThereIsWhereALineTakesFromIsRefused() throws SQLException {
    var two = two("transfer-bucket");
    var s = two.shop();
    Map<String, String> bodies = new LinkedHashMap<>();
    Map<String, String> expected = new LinkedHashMap<>();
    bodies.put("on hand", two.from(line(s.loose(), "7.6")));
    expected.put("on hand", "422 {lines[0].quantity=Only 7.5 on hand: count the stock instead}");
    // 15 are on hand, 3 of them in a lot.
    bodies.put("in no lot", two.from(line(s.small(), "13")));
    expected.put(
        "in no lot",
        "422 {lines[0].quantity=Only 12 without a lot: move its lots, or count}");
    bodies.put("in the lot", two.lots(lotLine(two.lot(), "4")));
    expected.put("in the lot", "422 {lotLines[0].quantity=Only 3 in this lot: count it instead}");
    bodies.put("a lot at the other", two.lots(lotLine(two.lot(), "1"), lotLine(two.cebuLot(), "1")));
    expected.put(
        "a lot at the other", "422 {lotLines[1].lotId=This lot is at another branch}");
    refused(two, bodies, expected);
  }

  // C-TR4
  @Test
  @TestSecurity(
      user = "transfer-untracked",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-untracked")})
  void whatIsNotTrackedIsRefused() throws SQLException {
    var two = two("transfer-untracked");
    var s = two.shop();
    refused(
        two,
        Map.of("untracked", two.from(line(s.small(), "1"), line(s.plain(), "1"))),
        Map.of("untracked", "409 Stock is not tracked for this product"));
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product SET lots_tracked = false WHERE id = ?", s.tocino());
    }
    refused(
        two,
        Map.of("a lot of no lots", two.lots(lotLine(two.lot(), "1"))),
        Map.of("a lot of no lots", "409 Lots are not tracked for this product"));
  }

  // C-TR4
  @Test
  @TestSecurity(
      user = "transfer-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-closed")})
  void nothingGoesFromAClosedBranchNorToOne() throws SQLException {
    var two = two("transfer-closed");
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, two.cebu());
    }
    long large = two.shop().large();
    Map<String, String> bodies = new LinkedHashMap<>();
    bodies.put("to", two.from(line(two.shop().small(), "1")));
    bodies.put(
        "from", TransferApi.body(two.cebu(), two.main(), UUID.randomUUID(), line(large, "1")));
    Map<String, String> expected = new LinkedHashMap<>();
    for (String way : bodies.keySet()) expected.put(way, "409 This branch is closed");
    refused(two, bodies, expected);
  }

  // C-TR4
  @Test
  @TestSecurity(
      user = "transfer-fifty-lots",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-fifty-lots")})
  void aFiftyFirstLotWithStockIsRefusedAtTheOtherBranch() throws SQLException {
    var two = two("transfer-fifty-lots");
    try (Connection c = source.getConnection()) {
      long there = BranchFixtures.level(c, two.cebu(), two.shop().small());
      for (int i = 2; i <= 50; i++) StockShop.lotAt(c, there, "L" + i, null, "1");
    }
    refused(
        two,
        Map.of("51st", two.lots(lotLine(two.lot(), "1"))),
        Map.of("51st", "409 This variant already has 50 lots with stock"));
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE stock_lot SET code = 'a1' WHERE id = ?", two.cebuLot());
    }
    assertEquals(201, TransferApi.send(two.lots(lotLine(two.lot(), "1"))).statusCode());
  }
}
