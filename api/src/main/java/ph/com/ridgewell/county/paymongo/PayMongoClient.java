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
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.OnlineRecords;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.outbound.BoundedBody;
import ph.com.ridgewell.county.paymongo.ProviderFailure.Kind;

/**
 * The calls to PayMongo (ADR 0027), each with the key of the business it is for. The address is the
 * deployment's configuration: never a request's, a row's or an answer's. ReportWordingTest leaves
 * this one source out, because a field of PayMongo's has the word that county's own text may not.
 */
@ApplicationScoped
public class PayMongoClient {
  private static final Duration CONNECT = Duration.ofSeconds(3);
  private static final Pattern SECRET = Pattern.compile("\\S+");
  private static final Pattern ADDRESS = SECRET;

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
            Map.of("data", Map.of("attributes", Map.of("url", url, "events", List.of(PayMongoJson.PAID)))));
    return new Webhook(
        text(endpoint, "/data/id", PayMongoJson.ID),
        new Secret(text(endpoint, "/data/attributes/secret_key", SECRET)));
  }

  /** A checkout session as PayMongo made it, and the address where it is paid. */
  public record Session(String id, String address) {}

  /**
   * Makes a session for an order, or answers the one this request key made already. It is paid by QR
   * Ph alone, with no fee added and nothing mailed in county's name, and says nothing of who pays.
   */
  public Session createSession(
      Secret key, UUID requestKey, long orderNumber, long centavos, String returnUrl) {
    var line =
        Map.of("name", "Order " + orderNumber, "amount", centavos, "currency", "PHP", "quantity", 1);
    var made =
        post(
            key,
            "/v2/checkout_sessions",
            Map.of(
                "data",
                Map.of(
                    "attributes",
                    Map.of(
                        "line_items", List.of(line),
                        "payment_method_types", List.of("qrph"),
                        "reference_number", "" + orderNumber,
                        "send_email_receipt", false,
                        "success_url", returnUrl,
                        "cancel_url", returnUrl))),
            "Idempotency-Key",
            requestKey.toString());
    return new Session(
        text(made, "/data/id", PayMongoJson.ID),
        text(made, "/data/attributes/checkout_url", ADDRESS));
  }

  /** Closes a session, so that nobody can pay it any more, and what PayMongo then says of it. */
  public OnlineRecords.Reading expireSession(Secret key, String id) {
    return PayMongoJson.reading(post(key, "/v1/checkout_sessions/" + id + "/expire", Map.of()));
  }

  /** What PayMongo says of a session now. */
  public OnlineRecords.Reading readSession(Secret key, String id) {
    return PayMongoJson.reading(sent(request(key, "/v1/checkout_sessions/" + id).GET()));
  }

  /** What the answer has there, when it is text of this form; anything else is no answer. */
  private static String text(JsonNode answer, String at, Pattern form) {
    var value = answer.at(at);
    if (!value.isTextual() || !form.matcher(value.textValue()).matches())
      throw new ProviderFailure(Kind.UNAVAILABLE);
    return value.textValue();
  }

  private JsonNode post(Secret key, String path, Map<String, Object> body, String... headers) {
    try {
      var request =
          request(key, path)
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
      if (headers.length > 0) request.headers(headers);
      return sent(request);
    } catch (IOException e) {
      throw new ProviderFailure(Kind.UNAVAILABLE);
    }
  }

  private HttpRequest.Builder request(Secret key, String path) {
    return HttpRequest.newBuilder(URI.create(api + path))
        .header("Authorization", "Basic " + credentials(key));
  }

  /** What PayMongo answered, or the failure that the answer is. */
  private JsonNode sent(HttpRequest.Builder request) {
    try {
      var answer = answer(request.build());
      if (answer.statusCode() / 100 != 2) throw new ProviderFailure(failure(answer.statusCode()));
      return json.readTree(answer.body());
    } catch (IOException e) {
      throw new ProviderFailure(Kind.UNAVAILABLE);
    }
  }

  /** What a status other than 2xx says; a 409 and a 429 are of now, and not of what was asked. */
  private static Kind failure(int status) {
    return switch (status) {
      case 401 -> Kind.KEY_REJECTED;
      case 404 -> Kind.UNKNOWN;
      case 409, 429 -> Kind.UNAVAILABLE;
      default -> status / 100 == 4 ? Kind.REFUSED : Kind.UNAVAILABLE;
    };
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
