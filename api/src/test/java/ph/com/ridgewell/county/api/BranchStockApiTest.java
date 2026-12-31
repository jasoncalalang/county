package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.LongFunction;
import org.junit.jupiter.api.Test;

/** What is done to the stock of one branch and leaves the others (plan PI15, B-ST2 to B-ST7). */
@QuarkusTest
class BranchStockApiTest {
  @Inject AgroalDataSource source;

  private static Map<String, String> errors(Response answer) {
    return answer.statusCode() == 422 ? answer.jsonPath().getMap("errors") : Map.of();
  }

  // B-ST2
  @Test
  @TestSecurity(
      user = "stock-nowhere",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-nowhere")})
  void everyWriteOfTheStockSaysWhere() throws SQLException {
    BranchWrites writes;
    List<Object> before;
    try (Connection c = source.getConnection()) {
      writes = BranchWrites.make(c, "stock-nowhere");
      before = writes.stored(c);
    }
    Map<String, String> expected = new TreeMap<>();
    Map<String, String> answered = new TreeMap<>();
    for (var write : writes.ofStock()) {
      Map<String, Response> sent = new LinkedHashMap<>();
      sent.put("left out", write.sendWithoutBranch());
      sent.put("null", write.send("null"));
      sent.forEach(
          (how, answer) -> {
            expected.put(write.name() + " " + how, "422 [" + write.field() + "]");
            answered.put(
                write.name() + " " + how, answer.statusCode() + " " + errors(answer).keySet());
          });
    }
    assertEquals(expected, answered);
    try (Connection c = source.getConnection()) {
      assertEquals(before, writes.stored(c));
    }
  }

  // B-ST2
  @Test
  @TestSecurity(
      user = "stock-at-cebu",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-at-cebu")})
  void aMoveIsOfTheNamedBranchAndSoIsTheRowItAnswersOnAReplayToo() throws SQLException {
    StockShop s;
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "stock-at-cebu");
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.stock(c, main, s.loose(), "50");
      BranchFixtures.stock(c, cebu, s.loose(), "2");
    }
    String body =
        StockApi.at(cebu, StockApi.adjustment("received", "3", null, UUID.randomUUID()));
    for (int status : new int[] {201, 200})
      StockApi.adjust(s.loose(), body)
          .then()
          .statusCode(status)
          .body("level.branchId", is((int) cebu))
          .body("level.onHand", is(5))
          .body("movement.branchId", is((int) cebu));
    StockApi.count(
            s.loose(),
            StockApi.at(cebu, StockApi.counted("4", "5", null, UUID.randomUUID())))
        .then()
        .statusCode(201)
        .body("level.branchId", is((int) cebu))
        .body("level.onHand", is(4));
    StockApi.reorder(s.loose(), StockApi.at(cebu, "{\"reorderPoint\":9}"))
        .then()
        .statusCode(200)
        .body("branchId", is((int) cebu))
        .body("low", is(true));
    try (Connection c = source.getConnection()) {
      assertEquals("50", BranchFixtures.onHand(c, main, s.loose()));
      assertEquals("4", BranchFixtures.onHand(c, cebu, s.loose()));
      assertEquals(
          List.of(Map.of("branch_id", cebu)),
          TestSql.rows(
              c,
              "SELECT DISTINCT branch_id FROM stock_movement WHERE tenant_id = ?",
              s.tenant()));
      assertEquals(
          List.of(Map.of("branch_id", cebu)),
          TestSql.rows(
              c,
              "SELECT branch_id FROM stock_level WHERE tenant_id = ? AND reorder_point IS NOT NULL",
              s.tenant()));
    }
  }

  // B-ST7
  @Test
  @TestSecurity(
      user = "stock-one-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-one-key")})
  void aKeyIsOfTheBranchItMovedAndOfNoOther() throws SQLException {
    StockShop s;
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "stock-one-key");
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      for (long branch : new long[] {main, cebu}) {
        BranchFixtures.stock(c, branch, s.loose(), "7");
        BranchFixtures.stock(c, branch, s.small(), "40");
      }
      StockShop.lots(c, s.tocino());
    }
    Map<String, LongFunction<Response>> sent = new LinkedHashMap<>();
    var adjusted = StockApi.adjustment("received", "2", null, UUID.randomUUID());
    sent.put("adjust", at -> StockApi.adjust(s.loose(), StockApi.at(at, adjusted)));
    var counted = StockApi.counted("5", "9", null, UUID.randomUUID());
    sent.put("count", at -> StockApi.count(s.loose(), StockApi.at(at, counted)));
    var received = LotApi.receipt("received", "2", "A1", null, null, UUID.randomUUID());
    sent.put("receive into a lot", at -> LotApi.receive(s.small(), StockApi.at(at, received)));
    var sorted = LotApi.sorting("3", "A1", null, null, UUID.randomUUID());
    sent.put("sort", at -> LotApi.sort(s.small(), StockApi.at(at, sorted)));
    var made = ProductionApi.made(s.loose(), "2");
    sent.put("made", at -> ProductionApi.record(StockApi.at(at, made)));
    Map<String, String> expected = new LinkedHashMap<>();
    Map<String, String> answered = new LinkedHashMap<>();
    for (var write : sent.entrySet()) {
      expected.put(write.getKey(), "201, 409 Idempotency key already used, 200");
      int first = write.getValue().apply(main).statusCode();
      List<Object> before = stored(s);
      var other = write.getValue().apply(cebu);
      String title = other.statusCode() == 409 ? other.path("title") : "";
      answered.put(
          write.getKey(),
          first
              + ", "
              + other.statusCode()
              + " "
              + title
              + ", "
              + write.getValue().apply(main).statusCode());
      assertEquals(before, stored(s), write.getKey());
    }
    assertEquals(expected, answered);
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ProductionApi.stored(c, s);
    }
  }
}
