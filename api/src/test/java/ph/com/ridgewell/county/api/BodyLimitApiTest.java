package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasKey;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

/** Z1 (plan PI8, A12): no request body over 1 MB is read, on any operation. */
@QuarkusTest
class BodyLimitApiTest {
  private static final int LIMIT = 1024 * 1024;

  @Inject AgroalDataSource source;

  @ConfigProperty(name = "quarkus.http.limits.max-body-size")
  String limit;

  /**
   * A product whose body is exactly {@code bytes} long, by white space JSON allows before its last
   * field, so the whole of it has to be read to find the price.
   */
  private static String product(String name, int bytes) {
    String start = "{\"name\":\"" + name + "\"," + inUnit("pack") + ",";
    String end = "\"price\":120}";
    return start + " ".repeat(bytes - start.length() - end.length()) + end;
  }

  private static Response post(String body) {
    return given().basePath("").contentType("application/json").body(body).post("/api/products");
  }

  private List<Object> names(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(c, "SELECT name FROM product WHERE tenant_id = ? ORDER BY id", tenant)
          .stream()
          .map(row -> row.get("name"))
          .toList();
    }
  }

  @Test
  @TestSecurity(
      user = "body-limit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "body-limit")})
  void aBodyOverOneMegabyteIsRefusedAndOneOfExactlyThatIsStillRead() throws SQLException {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "body-limit");
    }
    assertEquals(413, post(product("Too large", LIMIT + 1)).statusCode());
    assertEquals(List.of(), names(tenant));

    post(product("x".repeat(81), LIMIT)).then().statusCode(422).body("errors", hasKey("name"));
    post(product("Just fits", LIMIT)).then().statusCode(201);
    assertEquals(List.of("Just fits"), names(tenant));
  }

  @Test
  @TestSecurity(
      user = "body-limit-chunked",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "body-limit-chunked")})
  void aBodyThatDoesNotDeclareItsLengthIsRefusedToo() throws Exception {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "body-limit-chunked");
    }
    byte[] body = product("Chunked", LIMIT + 1).getBytes(StandardCharsets.UTF_8);
    var request =
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + RestAssured.port + "/api/products"))
            .header("content-type", "application/json")
            .POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
            .build();
    try (var client = HttpClient.newHttpClient()) {
      assertEquals(413, client.send(request, BodyHandlers.discarding()).statusCode());
    } catch (IOException closed) {
      // The server stops reading at the limit and closes: the 413 may be lost with the connection.
    }
    assertEquals(List.of(), names(tenant));
  }

  @Test
  void theLimitIsStatedInTheConfiguration() {
    assertEquals("1M", limit);
  }
}
