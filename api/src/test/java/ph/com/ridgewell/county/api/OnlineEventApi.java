package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import javax.sql.DataSource;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.Sessions;
import ph.com.ridgewell.county.paymongo.Signed;

/** What PayMongo sends to county's endpoint (plan PI17). */
final class OnlineEventApi {
  private OnlineEventApi() {}

  /** A body sent to an endpoint, with this signature; null for none. */
  static Response send(String hook, String signature, String body) {
    var request =
        given()
            .basePath("")
            .contentType("application/json")
            .body(body.getBytes(StandardCharsets.UTF_8));
    if (signature != null) request.header("Paymongo-Signature", signature);
    return request.post("/api/webhooks/paymongo/" + hook);
  }

  /** The session an order was given last, and the endpoint that is told of it. */
  record Opened(String session, String hook, String secret, Mode mode) {
    /** PayMongo tells this, signed, at this moment. */
    Response tells(Instant at, String body) {
      return send(hook, Signed.header(secret, mode, at, body), body);
    }

    /** PayMongo tells that so many centavos were paid by QR Ph. */
    Response paid(Instant at, long centavos) {
      return tells(at, Sessions.envelope(Sessions.PAID, pays(centavos)));
    }

    /** The session with such a payment. */
    String pays(long centavos) {
      return holds(Sessions.paid(session, centavos));
    }

    /** The session with these payments. */
    String holds(String... payments) {
      return Sessions.session(session, "\"active\"", payments);
    }
  }

  static Opened opened(DataSource source, FakePayMongo payMongo, long order) throws SQLException {
    try (var c = source.getConnection()) {
      var row =
          TestSql.one(
              c,
              "SELECT s.provider_id, c.hook, c.live FROM payment_session s JOIN payment_connection"
                  + " c ON c.id = s.connection_id WHERE s.order_id = ? ORDER BY s.id DESC LIMIT 1",
              order);
      String hook = (String) row.get("hook");
      return new Opened(
          (String) row.get("provider_id"),
          hook,
          payMongo.signingSecret(hook),
          (Boolean) row.get("live") ? Mode.LIVE : Mode.TEST);
    }
  }
}
