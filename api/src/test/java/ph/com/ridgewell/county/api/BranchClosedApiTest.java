package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static ph.com.ridgewell.county.TestClock.manila;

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
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What a closed branch no longer takes, and what of it is still put right (plan PI15, B-BR7). */
@QuarkusTest
class BranchClosedApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop that tracks tocino by lot and longganisa without, with stock of both at a branch. */
  private record Closed(StockShop shop, long branch, long lot) {}

  /** The branch is still open: each test closes it when it has done what comes before. */
  private Closed shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      long cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.stock(c, cebu, s.small(), "20");
      BranchFixtures.stock(c, cebu, s.loose(), "20");
      StockShop.lots(c, s.tocino());
      return new Closed(
          s,
          cebu,
          StockShop.lotAt(c, BranchFixtures.level(c, cebu, s.small()), "A1", null, "5"));
    }
  }

  private void close(Closed of) throws SQLException {
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, of.branch());
    }
  }

  private List<Object> stored(Closed of) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ProductionApi.stored(c, of.shop());
    }
  }

  private static UUID key() {
    return UUID.randomUUID();
  }

  // B-BR7
  @Test
  @TestSecurity(
      user = "closed-writes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "closed-writes")})
  void nothingMovesAtAClosedBranch() throws SQLException {
    var of = shop("closed-writes");
    var s = of.shop();
    long at = of.branch();
    Map<String, Supplier<Response>> writes = new LinkedHashMap<>();
    writes.put(
        "adjust",
        () ->
            StockApi.adjust(
                s.loose(), StockApi.at(at, StockApi.adjustment("received", "2", null, key()))));
    writes.put(
        "count",
        () ->
            StockApi.count(s.loose(), StockApi.at(at, StockApi.counted("19", "20", null, key()))));
    writes.put(
        "reorder point",
        () -> StockApi.reorder(s.loose(), StockApi.at(at, "{\"reorderPoint\":5}")));
    writes.put(
        "receive into a lot",
        () ->
            LotApi.receive(
                s.small(),
                StockApi.at(at, LotApi.receipt("received", "2", "B1", null, null, key()))));
    writes.put(
        "sort",
        () ->
            LotApi.sort(
                s.small(), StockApi.at(at, LotApi.sorting("2", "B1", null, null, key()))));
    writes.put("remove from a lot", () -> LotApi.remove(of.lot(), "damaged", "1"));
    writes.put("count a lot", () -> LotApi.count(of.lot(), "4", "5"));
    writes.put(
        "made", () -> ProductionApi.record(StockApi.at(at, ProductionApi.made(s.loose(), "2"))));
    close(of);
    var before = stored(of);
    Map<String, String> expected = new LinkedHashMap<>();
    Map<String, String> answered = new LinkedHashMap<>();
    for (var write : writes.entrySet()) {
      var answer = write.getValue().get();
      expected.put(write.getKey(), "409 This branch is closed");
      answered.put(write.getKey(), answer.statusCode() + " " + answer.path("detail"));
    }
    assertEquals(expected, answered);
    assertEquals(before, stored(of));
  }

  // B-BR7
  @Test
  @TestSecurity(
      user = "closed-calendar",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "closed-calendar")})
  void theCalendarOfAClosedBranchIsReadAndNotChanged() throws SQLException {
    var of = shop("closed-calendar");
    close(of);
    List<String> before;
    try (Connection c = source.getConnection()) {
      before = BranchCalendarApiTest.stored(c, of.shop().tenant());
    }
    Map<String, String> expected = new LinkedHashMap<>();
    Map<String, String> answered = new LinkedHashMap<>();
    for (var query : BranchQueries.ofCalendar(BranchCalendarApiTest.inAMonth())) {
      var answer = query.send(of.branch());
      boolean read = query.method().equals("GET");
      expected.put(query.name(), read ? "200" : "409 This branch is closed");
      answered.put(
          query.name(),
          answer.statusCode() == 409 ? "409 " + answer.path("detail") : "" + answer.statusCode());
    }
    assertEquals(expected, answered);
    try (Connection c = source.getConnection()) {
      assertEquals(before, BranchCalendarApiTest.stored(c, of.shop().tenant()));
    }
  }

  // B-BR7: what a key wrote is answered whatever became of the branch since.
  @Test
  @TestSecurity(
      user = "closed-replay",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "closed-replay")})
  void whatWasDoneBeforeTheCloseIsStillAnswered() throws SQLException {
    var of = shop("closed-replay");
    String received =
        StockApi.at(of.branch(), StockApi.adjustment("received", "2", null, key()));
    String made = StockApi.at(of.branch(), ProductionApi.made(of.shop().loose(), "2"));
    StockApi.adjust(of.shop().loose(), received).then().statusCode(201);
    ProductionApi.record(made).then().statusCode(201);
    close(of);
    var before = stored(of);
    StockApi.adjust(of.shop().loose(), received).then().statusCode(200);
    ProductionApi.record(made).then().statusCode(200);
    assertEquals(before, stored(of));
  }

  // B-LT3
  @Test
  @TestSecurity(
      user = "closed-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "closed-lot")})
  void theLotOfAClosedBranchIsCorrectedAndNothingMoves() throws SQLException {
    clock.pin(manila("2027-02-14T10:00:00"));
    var of = shop("closed-lot");
    close(of);
    List<Object> levels;
    try (Connection c = source.getConnection()) {
      levels = levels(c, of);
    }
    LotApi.correct(of.lot(), "A2", "2027-03-14")
        .then()
        .statusCode(200)
        .body("code", is("A2"))
        .body("expiresOn", is("2027-03-14"));
    try (Connection c = source.getConnection()) {
      assertEquals(levels, levels(c, of));
      assertNotEquals(List.of(), AuditRows.entries(c, of.shop().tenant()));
    }
  }

  private static List<Object> levels(Connection c, Closed of) throws SQLException {
    return List.of(
        TestSql.rows(
            c, "SELECT * FROM stock_level WHERE tenant_id = ? ORDER BY id", of.shop().tenant()),
        TestSql.rows(
            c,
            "SELECT * FROM stock_movement WHERE tenant_id = ? ORDER BY id",
            of.shop().tenant()));
  }
}
