package ph.com.ridgewell.county.paymongo;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * PayMongo for the whole suite, on a free port of this machine, so that no test ever calls the real
 * one. It also gives the run a sealing key, made at random. It answers as PayMongo's own pages say,
 * which is not proof that PayMongo does (plan PI17, 6.3).
 */
@QuarkusTestResource(FakePayMongo.class)
public final class FakePayMongo implements QuarkusTestResourceLifecycleManager {
  /** One for the run: an application started again over the same schema still opens what it sealed. */
  private static final String SEALING_KEY = Base64.getEncoder().encodeToString(random(32));

  /** A request as it came. */
  public record Call(String method, String path, String authorization, String body) {
    /** The user of the Basic authentication with no password, which is how PayMongo takes a key. */
    public String key() {
      String credentials =
          new String(
              Base64.getDecoder().decode(authorization.replaceFirst("^Basic ", "")),
              StandardCharsets.UTF_8);
      return credentials.substring(0, credentials.length() - 1);
    }
  }

  /** Longer than any deadline a test allows, and short enough for a run that waits it out. */
  private static final long STALL_SECONDS = 10;

  /** How a call is answered once it was read. */
  private interface Answer {
    void to(HttpExchange exchange) throws IOException;
  }

  private final List<Call> calls = new CopyOnWriteArrayList<>();
  private final List<String> issued = new CopyOnWriteArrayList<>();
  private volatile Answer next = this::endpoint;
  private volatile CountDownLatch stall = new CountDownLatch(1);
  private ExecutorService pool;
  private HttpServer server;

  private final Map<String, String> sealing =
      new HashMap<>(Map.of("county.secrets-key", SEALING_KEY));

  /** For a profile of a test class: these instead of the sealing key every other class has. */
  @Override
  public void init(Map<String, String> keys) {
    if (keys.isEmpty()) return;
    sealing.clear();
    sealing.putAll(keys);
  }

  private static byte[] random(int bytes) {
    byte[] random = new byte[bytes];
    new SecureRandom().nextBytes(random);
    return random;
  }

  @Override
  public Map<String, String> start() {
    try {
      pool = Executors.newCachedThreadPool();
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.setExecutor(pool);
      server.createContext("/", this::answer);
      server.start();
    } catch (IOException e) {
      throw new IllegalStateException("Cannot start the fake of PayMongo", e);
    }
    Map<String, String> config = new HashMap<>(sealing);
    config.put("county.paymongo.api-url", "http://127.0.0.1:" + server.getAddress().getPort());
    return config;
  }

  @Override
  public void inject(TestInjector injector) {
    injector.injectIntoFields(this, new TestInjector.MatchesType(FakePayMongo.class));
  }

  @Override
  public void stop() {
    if (server != null) server.stop(0);
    if (pool != null) pool.shutdownNow();
  }

  /** Forgets every call, and answers as PayMongo does when all is well. */
  public void reset() {
    calls.clear();
    next = this::endpoint;
    stall.countDown();
    stall = new CountDownLatch(1);
  }

  /** Reads every call from now on and sends nothing. */
  public void stallsBeforeItsHeaders() {
    var until = stall;
    next = exchange -> stall(until);
  }

  /** Sends the headers of every answer from now on, the start of its body, and then nothing. */
  public void stallsInItsBody() {
    var until = stall;
    next =
        exchange -> {
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, 1000);
          exchange.getResponseBody().write("{\"data\":".getBytes(StandardCharsets.UTF_8));
          exchange.getResponseBody().flush();
          stall(until);
        };
  }

  /** Closes every connection from now on without an answer. */
  public void hangsUp() {
    next = HttpExchange::close;
  }

  /** Sends every call from now on to this address. */
  public void redirectsTo(String address) {
    next =
        exchange -> {
          exchange.getResponseHeaders().set("Location", address);
          exchange.sendResponseHeaders(307, -1);
        };
  }

  private static void stall(CountDownLatch until) {
    try {
      until.await(STALL_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** Answers every call from now on with this. */
  public void answers(int status, String json) {
    next = exchange -> send(exchange, status, json);
  }

  /** What came since the last {@link #reset()}, in order. */
  public List<Call> calls() {
    return List.copyOf(calls);
  }

  /** The signing secret of the endpoint registered last. */
  public String signingSecret() {
    return issued.getLast();
  }

  private void answer(HttpExchange exchange) throws IOException {
    try (exchange) {
      calls.add(
          new Call(
              exchange.getRequestMethod(),
              exchange.getRequestURI().toString(),
              exchange.getRequestHeaders().getFirst("Authorization"),
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
      next.to(exchange);
    }
  }

  private static void send(HttpExchange exchange, int status, String json) throws IOException {
    byte[] body = json.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, body.length);
    exchange.getResponseBody().write(body);
  }

  /** A new endpoint, as the answer to {@code POST /v1/webhooks}, with a signing secret of its own. */
  private void endpoint(HttpExchange exchange) throws IOException {
    issued.add("whsk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(random(18)));
    send(
        exchange,
        200,
        """
        {"data":{"id":"hook_%d","type":"webhook","attributes":{"secret_key":"%s","status":"enabled"}}}
        """
            .formatted(issued.size(), issued.getLast()));
  }
}
