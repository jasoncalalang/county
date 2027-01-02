package ph.com.ridgewell.county.semaphore;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.domain.SmsRules.State;
import ph.com.ridgewell.county.outbound.BoundedBody;
import ph.com.ridgewell.county.semaphore.SemaphoreFailure.Kind;

/**
 * The calls to Semaphore (ADR 0028), each with the key of the business it is for. The address is the
 * deployment's configuration: never a request's, a row's or an answer's. Of an answer only what is
 * named here is read: the rest has the account's email address and the number that was texted.
 */
@ApplicationScoped
public class SemaphoreClient {
  private static final Duration CONNECT = Duration.ofSeconds(3);

  /** What Semaphore calls a text or an account. */
  private static final Pattern ID = Pattern.compile("[0-9]{1,40}");

  private static final Outcome UNKNOWN = new Outcome(State.UNKNOWN, null);
  private static final Outcome FAILED = new Outcome(State.FAILED, null);

  private final HttpClient http =
      HttpClient.newBuilder()
          .followRedirects(HttpClient.Redirect.NEVER)
          .connectTimeout(CONNECT)
          .build();
  private final ObjectMapper json;
  private final String api;
  private final Duration deadline;

  @Inject
  SemaphoreClient(
      ObjectMapper json, @ConfigProperty(name = "county.semaphore.api-url") String api) {
    this(json, api, SmsRules.DEADLINE);
  }

  /** Waits this long for a whole answer. */
  SemaphoreClient(ObjectMapper json, String api, Duration deadline) {
    this.json = json;
    this.api = api;
    this.deadline = deadline;
  }

  /**
   * What became of a text.
   *
   * @param ref what Semaphore calls it; null unless it was sent
   */
  public record Outcome(State state, String ref) {}

  /**
   * Sends one text once. Semaphore has no key by which a request sent again is the same one, and
   * does not say what a refusal looks like: so a text was sent only if it says so, failed only if it
   * says so, and is else not known.
   *
   * @param sender a sender name of the account; null for the one it has
   */
  public Outcome send(Secret key, String sender, String number, String text) {
    Map<String, String> fields = new LinkedHashMap<>();
    fields.put("apikey", key.reveal());
    fields.put("number", number);
    fields.put("message", text);
    if (sender != null) fields.put("sendername", sender);
    return answer(
            HttpRequest.newBuilder(URI.create(api + "/api/v4/messages"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(fields)))
                .build())
        .filter(answer -> answer.statusCode() / 100 == 2)
        .map(answer -> outcome(json(answer).path(0)))
        .orElse(UNKNOWN);
  }

  /**
   * Has Semaphore say that it knows an account of this key, or throws {@link SemaphoreFailure}. The
   * one call with the key in its address: Semaphore takes it nowhere else here.
   */
  public void account(Secret key) {
    var answer =
        answer(
                HttpRequest.newBuilder(
                        URI.create(api + "/api/v4/account?" + form(Map.of("apikey", key.reveal()))))
                    .GET()
                    .build())
            .orElseThrow(() -> new SemaphoreFailure(Kind.UNAVAILABLE));
    switch (answer.statusCode()) {
      case 200 -> {
        if (!ID.matcher(json(answer).path("account_id").asText()).matches())
          throw new SemaphoreFailure(Kind.KEY_REFUSED);
      }
      case 401, 403 -> throw new SemaphoreFailure(Kind.KEY_REFUSED);
      default -> throw new SemaphoreFailure(Kind.UNAVAILABLE);
    }
  }

  /** What Semaphore says of the one text it was asked for. */
  private static Outcome outcome(JsonNode told) {
    String id = told.path("message_id").asText();
    return switch (told.path("status").asText().toLowerCase(Locale.ROOT)) {
      case "failed", "refunded" -> FAILED;
      case "queued", "pending", "sent" ->
          ID.matcher(id).matches() ? new Outcome(State.SENT, id) : UNKNOWN;
      default -> UNKNOWN;
    };
  }

  private static String form(Map<String, String> fields) {
    return fields.entrySet().stream()
        .map(field -> field.getKey() + "=" + URLEncoder.encode(field.getValue(), StandardCharsets.UTF_8))
        .collect(Collectors.joining("&"));
  }

  /** The body, or nothing at all when it is no JSON. */
  private JsonNode json(HttpResponse<byte[]> answer) {
    try {
      return json.readTree(answer.body());
    } catch (IOException e) {
      return json.missingNode();
    }
  }

  /**
   * The whole answer, or nothing once the deadline has passed or the exchange failed; what went
   * wrong is dropped, because it can name the address.
   */
  private Optional<HttpResponse<byte[]>> answer(HttpRequest request) {
    var coming = http.sendAsync(request, head -> new BoundedBody(SmsRules.ANSWER_MAX));
    try {
      return Optional.of(coming.get(deadline.toMillis(), TimeUnit.MILLISECONDS));
    } catch (ExecutionException | TimeoutException e) {
      return Optional.empty();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    } finally {
      // Ends the exchange when it is still going on, and does nothing to one that is done.
      coming.cancel(true);
    }
  }
}
