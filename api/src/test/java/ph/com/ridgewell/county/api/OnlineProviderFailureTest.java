package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.net.InetSocketAddress;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.ShortDeadline;

/** PayMongo is down, slow, or answers what is no answer of its own (plan PI17, A-C2, T13, T14). */
@QuarkusTest
class OnlineProviderFailureTest {
  private static final String SAYS =
      "PayMongo could not confirm this key. Nothing was changed. Try again.";

  /** The deadline and what the rest of a request may take, well under the fake's stall. */
  private static final Duration LONGEST = ShortDeadline.DEADLINE.plusSeconds(3);

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(TestClock.manila(PaymentShop.TODAY + "T10:00:00"));
    payMongo.reset();
  }

  @AfterEach
  void release() {
    payMongo.reset();
    clock.release();
  }

  private PaymentShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, subject);
    }
  }

  private void nothingStored(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), OnlineFixtures.connections(c, s.tenant()));
      assertEquals(List.of(), AuditRows.entries(c, s.tenant()));
    }
  }

  /** What is wrong with the answer to this call; nothing when it is the 503, in time. */
  private String wrong(PaymentShop s) throws SQLException {
    long start = System.nanoTime();
    Response answer = OnlineApi.connect(OnlineApi.testKey('f'));
    var took = Duration.ofNanos(System.nanoTime() - start);
    if (answer.statusCode() != 503) return "" + answer.statusCode();
    answer
        .then()
        .contentType("application/problem+json")
        .body("title", is("Service Unavailable"))
        .body("detail", is(SAYS))
        .body("errors", aMapWithSize(0));
    nothingStored(s);
    return took.compareTo(LONGEST) < 0 ? null : "took " + took;
  }

  private static String endpoint(String id, String secret) {
    return "{\"data\":{\"id\":" + id + ",\"attributes\":{\"secret_key\":" + secret + "}}}";
  }

  @Test
  @TestSecurity(
      user = "online-down",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-down")})
  void whatIsNoAnswerOfPayMongosIsA503InTimeAndNothingIsStored() throws Exception {
    var s = shop("online-down");
    String good = "\"whsk_" + "s".repeat(24) + "\"";
    Map<String, Runnable> failures = new LinkedHashMap<>();
    for (int status : List.of(500, 503, 429, 409, 404, 403, 400))
      failures.put(
          "status " + status,
          () -> payMongo.answers(status, "{\"errors\":[{\"detail\":\"words of PayMongo\"}]}"));
    failures.put("no JSON", () -> payMongo.answers(200, "<html>words of PayMongo</html>"));
    failures.put("nothing", () -> payMongo.answers(200, ""));
    failures.put("no id", () -> payMongo.answers(200, endpoint("null", good)));
    failures.put("an empty id", () -> payMongo.answers(200, endpoint("\"\"", good)));
    failures.put(
        "an id too long", () -> payMongo.answers(200, endpoint("\"" + "h".repeat(61) + "\"", good)));
    failures.put("no secret", () -> payMongo.answers(200, endpoint("\"hook_1\"", "null")));
    failures.put("an empty secret", () -> payMongo.answers(200, endpoint("\"hook_1\"", "\"\"")));
    failures.put(
        "more than 1 MiB",
        () ->
            payMongo.answers(
                200, endpoint("\"hook_1\"", good) + " ".repeat(1_048_577)));
    failures.put("a hang-up", payMongo::hangsUp);
    failures.put("a stall before the headers", payMongo::stallsBeforeItsHeaders);
    failures.put("a stall in the body", payMongo::stallsInItsBody);

    Map<String, String> wrong = new LinkedHashMap<>();
    for (var failure : failures.entrySet()) {
      payMongo.reset();
      failure.getValue().run();
      String came = wrong(s);
      if (came != null) wrong.put(failure.getKey(), came);
      else assertEquals(1, payMongo.calls().size(), failure.getKey());
    }
    assertEquals(Map.of(), wrong);

    payMongo.reset();
    payMongo.answers(200, endpoint("\"" + "h".repeat(60) + "\"", good));
    OnlineApi.connect(OnlineApi.testKey('f')).then().statusCode(200);
  }

  // T13
  @Test
  @TestSecurity(
      user = "online-redirect",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-redirect")})
  void aRedirectIsNotFollowed() throws Exception {
    var s = shop("online-redirect");
    var calls = new AtomicInteger();
    var elsewhere = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    elsewhere.createContext(
        "/",
        exchange -> {
          calls.incrementAndGet();
          exchange.sendResponseHeaders(204, -1);
          exchange.close();
        });
    elsewhere.start();
    try {
      payMongo.redirectsTo(
          "http://127.0.0.1:" + elsewhere.getAddress().getPort() + "/v1/webhooks");
      assertEquals(null, wrong(s));
      assertEquals(0, calls.get());
    } finally {
      elsewhere.stop(0);
    }
  }

  // T14
  @Test
  @TestSecurity(
      user = "online-stall",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-stall")})
  void whilePayMongoStallsASaveOfTheSettingsAndAPlacementFinish() throws Exception {
    var s = shop("online-stall");
    payMongo.stallsBeforeItsHeaders();
    var pool = Executors.newSingleThreadExecutor();
    try {
      var connecting = pool.submit(() -> OnlineApi.connect(OnlineApi.testKey('f')));
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
      while (payMongo.calls().isEmpty() && System.nanoTime() < until) Thread.sleep(10);
      assertEquals(1, payMongo.calls().size());

      given()
          .basePath("")
          .contentType("application/json")
          .body("{\"name\":\"Nena's\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6]}")
          .put("/api/settings")
          .then()
          .statusCode(200);
      given()
          .basePath("")
          .contentType("application/json")
          .body(
              "{\"lines\":[{"
                  + CatalogFixtures.baseOf(s.ham())
                  + ",\"quantity\":1}],\"note\":\"\",\"idempotencyKey\":\""
                  + UUID.randomUUID()
                  + "\"}")
          .post("/api/order/" + s.rosa().token() + "/orders")
          .then()
          .statusCode(201);
      assertFalse(connecting.isDone(), "the save and the placement waited for PayMongo");
      connecting.get(30, TimeUnit.SECONDS).then().statusCode(503);
    } finally {
      pool.shutdownNow();
    }
    try (Connection c = source.getConnection()) {
      assertTrue(OnlineFixtures.connections(c, s.tenant()).isEmpty());
    }
  }
}
