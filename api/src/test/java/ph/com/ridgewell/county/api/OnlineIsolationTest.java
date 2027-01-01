package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A business's PayMongo account and who is not of it (plan PI17, A-I1 and A-Z1). */
@QuarkusTest
class OnlineIsolationTest {
  @Inject AgroalDataSource source;

  // A-Z1, T3
  @Test
  void theConnectionRefusesNoCredentialAndALinkTokenAndIsNotUnderTheLink() throws SQLException {
    String token;
    try (Connection c = source.getConnection()) {
      token = PaymentShop.make(c, "online-link-" + UUID.randomUUID()).rosa().token();
    }
    var operations =
        AccessTable.LEVELS.keySet().stream().filter(o -> o.endsWith(OnlineApi.PATH)).toList();
    assertFalse(operations.isEmpty());
    for (String operation : operations) {
      String verb = operation.split(" ")[0];
      for (String bearer : List.of("", "Bearer " + token)) {
        var request =
            given()
                .basePath("")
                .contentType("application/json")
                .body(AccessTable.validBody(operation));
        if (!bearer.isEmpty()) request.header("Authorization", bearer);
        request.request(verb, "/api/" + OnlineApi.PATH).then().statusCode(401);
      }
      given()
          .basePath("")
          .contentType("application/json")
          .body(AccessTable.validBody(operation))
          .request(verb, "/api/order/" + token + "/" + OnlineApi.PATH)
          .then()
          .statusCode(404);
    }
  }
}
