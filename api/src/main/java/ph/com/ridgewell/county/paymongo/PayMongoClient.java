package ph.com.ridgewell.county.paymongo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.Secret;

/**
 * The calls to PayMongo (ADR 0027), each with the key of the business it is for. The address is the
 * deployment's configuration: never a request's, a row's or an answer's.
 */
@ApplicationScoped
public class PayMongoClient {
  /** The one event county asks for: a checkout session was paid. */
  private static final String PAID = "checkout_session.payment.paid";

  private final HttpClient http = HttpClient.newHttpClient();

  private final ObjectMapper json;
  private final String api;

  @Inject
  PayMongoClient(
      ObjectMapper json, @ConfigProperty(name = "county.paymongo.api-url") String api) {
    this(json, api, null);
  }

  /** Waits this long for a whole answer. */
  PayMongoClient(ObjectMapper json, String api, Duration deadline) {
    this.json = json;
    this.api = api;
  }

  /** An endpoint as PayMongo registered it, and what it will sign its events with. */
  public record Webhook(String id, Secret secret) {}

  /** Has PayMongo send what is paid into the key's account to this address. */
  public Webhook registerWebhook(Secret key, String url) {
    var endpoint =
        post(
            key,
            "/v1/webhooks",
            Map.of("data", Map.of("attributes", Map.of("url", url, "events", List.of(PAID)))));
    return new Webhook(
        endpoint.at("/data/id").asText(),
        new Secret(endpoint.at("/data/attributes/secret_key").asText()));
  }

  private JsonNode post(Secret key, String path, Map<String, Object> body) {
    try {
      var request =
          HttpRequest.newBuilder(URI.create(api + path))
              .header("Authorization", "Basic " + credentials(key))
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
              .build();
      var answer = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
      if (answer.statusCode() == 401) throw new ProviderFailure(ProviderFailure.Kind.KEY_REJECTED);
      return json.readTree(answer.body());
    } catch (IOException e) {
      throw new IllegalStateException("PayMongo was not reached");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("The call to PayMongo was interrupted");
    }
  }

  /** The key as the user of Basic authentication, with no password. */
  private static String credentials(Secret key) {
    return Base64.getEncoder()
        .encodeToString((key.reveal() + ":").getBytes(StandardCharsets.UTF_8));
  }
}
