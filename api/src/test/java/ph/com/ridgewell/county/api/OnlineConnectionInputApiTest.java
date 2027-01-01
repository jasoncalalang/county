package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.hasKey;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.paymongo.FakePayMongo;

/** What is no secret key of PayMongo's is refused, and nothing is stored (plan PI17, A-V1, T11). */
@QuarkusTest
class OnlineConnectionInputApiTest {
  private static final String FORM =
      "Enter the secret key as PayMongo shows it, starting with sk_test_ or sk_live_";

  /** What PayMongo says of a key it does not know; its words must not reach the owner. */
  static final String UNKNOWN_KEY =
      "{\"errors\":[{\"code\":\"api_key_invalid\",\"detail\":\"API key is not known here\"}]}";

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;

  @BeforeEach
  void forgetCalls() {
    payMongo.reset();
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  private void nothingStored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), OnlineFixtures.connections(c, tenant));
      assertEquals(List.of(), AuditRows.entries(c, tenant));
    }
  }

  /** A body whose key is refused: what it sends, and what says so beside the field. */
  private record Bad(String json, String message) {}

  private static Bad text(String key, String message) {
    return new Bad("\"" + key + "\"", message);
  }

  @Test
  @TestSecurity(
      user = "online-input",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-input")})
  void whatIsNoSecretKeyIsRefusedOnTheFieldWithoutACallAndIsNotRepeated() throws SQLException {
    long tenant = business("online-input");
    String rest = "a".repeat(24);
    for (Bad bad :
        List.of(
            new Bad("null", "Enter the secret key"),
            new Bad("1234567890123", "Enter text"),
            new Bad("[\"" + OnlineApi.testKey('l') + "\"]", "Enter text"),
            text("", FORM),
            text("   ", FORM),
            text("sk_test_" + "a".repeat(193), FORM),
            text("sk_test_" + "a".repeat(7), FORM),
            text("sk_other_" + rest, FORM),
            text("sk_test_aaaa aaaa" + rest, FORM),
            text(" sk_test_" + rest, FORM),
            text("sk_test_aaaa-aaaa" + rest, FORM),
            text("sk_test_aaaa\\n" + rest, FORM),
            text(
                "pk_test_" + rest,
                "This is the public key. Enter the secret key, which starts with sk_"))) {
      var answer = OnlineApi.send("{\"secretKey\":" + bad.json() + "}");
      answer
          .then()
          .statusCode(422)
          .contentType("application/problem+json")
          .body("detail", is("Check the submitted fields"))
          .body("errors", is(Map.of("secretKey", bad.message())));
      if (bad.json().length() > 6)
        assertFalse(
            answer.asString().contains(bad.json().replaceAll("[\"\\[\\]]", "")),
            "it repeats what was sent");
      assertFalse(answer.asString().contains(rest), "it repeats what was sent");
    }
    assertEquals(List.of(), payMongo.calls());
    nothingStored(tenant);

    OnlineApi.connect("sk_test_" + "a".repeat(192)).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "online-input-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-input-none")})
  void aMissingBodyAndAMissingKeyAreRefused() throws SQLException {
    long tenant = business("online-input-none");
    OnlineApi.send("").then().statusCode(422).body("errors", hasKey("body"));
    OnlineApi.send("{}")
        .then()
        .statusCode(422)
        .body("errors", hasEntry("secretKey", "Enter the secret key"));
    assertEquals(List.of(), payMongo.calls());
    nothingStored(tenant);
  }

  @Test
  @TestSecurity(
      user = "online-key-rejected",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-key-rejected")})
  void aKeyPayMongoDoesNotAcceptIsRefusedOnTheField() throws SQLException {
    long tenant = business("online-key-rejected");
    payMongo.answers(401, UNKNOWN_KEY);
    String key = OnlineApi.testKey('r');
    var answer = OnlineApi.connect(key);
    answer
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body(
            "errors", is(Map.of("secretKey", "PayMongo did not accept this key")));
    assertFalse(answer.asString().contains(key), "it repeats the key");
    assertFalse(answer.asString().contains("not known here"), "it repeats PayMongo's answer");
    assertEquals(1, payMongo.calls().size());
    nothingStored(tenant);

    payMongo.reset();
    OnlineApi.connect(key).then().statusCode(200);
  }
}
