package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static ph.com.ridgewell.county.api.NotificationApi.list;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Paging;

/** What may not be asked of the notifications (plan PI19, A-V1): refused on its field. */
@QuarkusTest
class NotificationInputApiTest {
  @Inject AgroalDataSource source;

  @Test
  @TestSecurity(
      user = "notification-input-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-input-list")})
  void aPageHasTheLimitAndTheCursorOfEveryList() throws SQLException {
    try (Connection c = source.getConnection()) {
      PaymentShop.make(c, "notification-input-list");
    }
    for (String limit : List.of("0", "201", "-1", "ten", ""))
      list("?limit=" + limit)
          .then()
          .statusCode(422)
          .body("errors.limit", is("Use a number from 1 to 200"))
          .body("errors.size()", is(1));
    for (String after :
        List.of("", "x", Cursors.PAYMENTS.encode(new Paging.PaymentKey(5)), "WyJuIiwwXQ"))
      list("?after=" + after)
          .then()
          .statusCode(422)
          .body("errors.after", is("Use the nextCursor of the previous page"))
          .body("errors.size()", is(1));
    list("?limit=200").then().statusCode(200);
  }
}
