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
}
