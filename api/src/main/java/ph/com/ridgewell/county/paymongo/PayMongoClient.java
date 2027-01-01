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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.ProviderFailure.Kind;

/**
 * The calls to PayMongo (ADR 0027), each with the key of the business it is for. The address is the
 * deployment's configuration: never a request's, a row's or an answer's.
 */
@ApplicationScoped
public class PayMongoClient {
  /** The one event county asks for: a checkout session was paid. */
  private static final String PAID = "checkout_session.payment.paid";

  private static final Duration CONNECT = Duration.ofSeconds(3);
  private static final Pattern ID = Pattern.compile("[A-Za-z0-9_]{1,60}");
  private static final Pattern SECRET = Pattern.compile("\\S+");

  private final HttpClient http =
      HttpClient.newBuilder()
          .followRedirects(HttpClient.Redirect.NEVER)
          .connectTimeout(CONNECT)
          .build();
  private final ObjectMapper json;
  private final String api;
  private final Duration deadline;

  @Inject
  PayMongoClient(
      ObjectMapper json, @ConfigProperty(name = "county.paymongo.api-url") String api) {
    this(json, api, OnlineRules.DEADLINE);
  }

  /** Waits this long for a whole answer. */
  PayMongoClient(ObjectMapper json, String api, Duration deadline) {
    this.json = json;
    this.api = api;
    this.deadline = deadline;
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
        text(endpoint, "/data/id", ID),
        new Secret(text(endpoint, "/data/attributes/secret_key", SECRET)));
  }

  /** What the answer has there, when it is text of this form; anything else is no answer. */
  private static String text(JsonNode answer, String at, Pattern form) {
    var value = answer.at(at);
    if (!value.isTextual() || !form.matcher(value.textValue()).matches())
      throw new ProviderFailure(Kind.UNAVAILABLE);
    return value.textValue();
  }

  private JsonNode post(Secret key, String path, Map<String, Object> body) {
    try {
      var answer =
          answer(
              HttpRequest.newBuilder(URI.create(api + path))
                  .header("Authorization", "Basic " + credentials(key))
                  .header("Content-Type", "application/json")
                  .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
                  .build());
      if (answer.statusCode() == 401) throw new ProviderFailure(Kind.KEY_REJECTED);
      if (answer.statusCode() / 100 != 2) throw new ProviderFailure(Kind.UNAVAILABLE);
      return json.readTree(answer.body());
    } catch (IOException e) {
      throw new ProviderFailure(Kind.UNAVAILABLE);
    }
  }

  /**
   * The whole answer, or the failure once the deadline has passed. {@link HttpRequest#timeout} would
   * not do: it is over when the headers are there, however long the body takes.
   */
  private HttpResponse<byte[]> answer(HttpRequest request) {
    var coming = http.sendAsync(request, head -> new BoundedBody(OnlineRules.ANSWER_MAX));
    try {
      return coming.get(deadline.toMillis(), TimeUnit.MILLISECONDS);
    } catch (ExecutionException | TimeoutException e) {
      throw new ProviderFailure(Kind.UNAVAILABLE);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ProviderFailure(Kind.UNAVAILABLE);
    } finally {
      // Ends the exchange when it is still going on, and does nothing to one that is done.
      coming.cancel(true);
    }
  }

  /** The key as the user of Basic authentication, with no password. */
  private static String credentials(Secret key) {
    return Base64.getEncoder()
        .encodeToString((key.reveal() + ":").getBytes(StandardCharsets.UTF_8));
  }
}
