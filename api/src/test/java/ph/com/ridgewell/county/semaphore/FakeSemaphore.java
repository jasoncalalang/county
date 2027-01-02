package ph.com.ridgewell.county.semaphore;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Semaphore for the whole suite, on a free port of this machine, so that no test ever calls the real
 * one. It answers as Semaphore's own page says, which is not proof that Semaphore does (plan PI19,
 * 6.3).
 */
@QuarkusTestResource(FakeSemaphore.class)
public final class FakeSemaphore implements QuarkusTestResourceLifecycleManager {
  /** What an operation is called. */
  public static final String SEND = "POST /api/v4/messages";

  public static final String ACCOUNT = "GET /api/v4/account";

  /** A request as it came; its query and its body as they were sent. */
  public record Call(String operation, String query, String contentType, String body) {
    /** What the body has as a form, by name. */
    public Map<String, String> form() {
      return fields(body);
    }

    /** What the query has, by name. */
    public Map<String, String> asked() {
      return fields(query == null ? "" : query);
    }

    private static Map<String, String> fields(String encoded) {
      Map<String, String> fields = new LinkedHashMap<>();
      for (String field : encoded.split("&")) {
        if (field.isEmpty()) continue;
        String[] parts = field.split("=", 2);
        if (fields.put(text(parts[0]), text(parts[1])) != null)
          throw new AssertionError(parts[0] + " came twice");
      }
      return fields;
    }

    private static String text(String encoded) {
      return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
    }
  }

  /** Longer than any deadline a test allows, and short enough for a run that waits it out. */
  private static final long STALL_SECONDS = 10;

  /** How a call is answered once it was read. */
  private interface Answer {
    void to(HttpExchange exchange, Call call) throws IOException;
  }

  private final List<Call> calls = new CopyOnWriteArrayList<>();
  private final Map<String, Answer> instead = new ConcurrentHashMap<>();
  private final AtomicLong messages = new AtomicLong(1000);
  private volatile CountDownLatch stall = new CountDownLatch(1);
  private ExecutorService pool;
  private HttpServer server;

  /** An API key whose text is this letter repeated: built, so that none looks like a real one. */
  public static String key(char letter) {
    return String.valueOf(letter).repeat(32);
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
      throw new IllegalStateException("Cannot start the fake of Semaphore", e);
    }
    return Map.of("county.semaphore.api-url", address());
  }

  /** Where it answers, with no slash at the end. */
  public String address() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @Override
  public void inject(TestInjector injector) {
    injector.injectIntoFields(this, new TestInjector.MatchesType(FakeSemaphore.class));
  }

  @Override
  public void stop() {
    if (server != null) server.stop(0);
    if (pool != null) pool.shutdownNow();
  }

  /** Forgets every call, and answers as Semaphore does when all is well. */
  public void reset() {
    calls.clear();
    instead.clear();
    stall.countDown();
    stall = new CountDownLatch(1);
  }

  /** Answers an operation from now on with this. */
  public void answers(String operation, int status, String body) {
    instead.put(operation, (exchange, call) -> send(exchange, status, body));
  }

  /** Reads every call of an operation from now on and sends nothing. */
  public void stallsBeforeItsHeaders(String operation) {
    var until = stall;
    instead.put(operation, (exchange, call) -> stall(until));
  }

  /** Sends the headers of every answer from now on, the start of its body, and then nothing. */
  public void stallsInItsBody(String operation) {
    var until = stall;
    instead.put(
        operation,
        (exchange, call) -> {
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, 1000);
          exchange.getResponseBody().write("[{\"message_id\":1,".getBytes(StandardCharsets.UTF_8));
          exchange.getResponseBody().flush();
          stall(until);
        });
  }

  /** Closes every connection of an operation from now on without an answer. */
  public void hangsUp(String operation) {
    instead.put(operation, (exchange, call) -> exchange.close());
  }

  /** Sends every call of an operation from now on to another address of its own. */
  public void redirects(String operation) {
    instead.put(
        operation,
        (exchange, call) -> {
          exchange.getResponseHeaders().set("Location", address() + "/elsewhere");
          exchange.sendResponseHeaders(307, -1);
        });
  }

  private static void stall(CountDownLatch until) {
    try {
      until.await(STALL_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** What came since the last {@link #reset()}, in order. */
  public List<Call> calls() {
    return List.copyOf(calls);
  }

  /** The texts that came since the last {@link #reset()}, in order. */
  public List<Call> texts() {
    return calls.stream().filter(call -> call.operation().equals(SEND)).toList();
  }

  private void answer(HttpExchange exchange) throws IOException {
    try (exchange) {
      var call =
          new Call(
              exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath(),
              exchange.getRequestURI().getRawQuery(),
              exchange.getRequestHeaders().getFirst("Content-Type"),
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      calls.add(call);
      instead.getOrDefault(call.operation(), this::usual).to(exchange, call);
    }
  }

  private static void send(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
    exchange.getResponseBody().write(bytes);
  }

  /** As Semaphore's page shows each of the two answers. */
  private void usual(HttpExchange exchange, Call call) throws IOException {
    switch (call.operation()) {
      case SEND -> send(exchange, 200, "[" + message(messages.incrementAndGet(), "Pending") + "]");
      case ACCOUNT ->
          send(
              exchange,
              200,
              "{\"account_id\":4711,\"account_name\":\"Rosa\",\"status\":\"Active\","
                  + "\"credit_balance\":1000}");
      default -> send(exchange, 404, "");
    }
  }

  /** What Semaphore says of one text: it names the account and the number, which nobody may keep. */
  public static String message(Object id, String status) {
    return "{\"message_id\":"
        + id
        + ",\"user_id\":4711,\"user\":\"rosa@example.test\",\"account\":\"Rosa\","
        + "\"recipient\":\"639171234567\",\"message\":\"Order 1\",\"sender_name\":\"SEMAPHORE\","
        + "\"network\":\"Globe\",\"status\":\""
        + status
        + "\",\"type\":\"Single\",\"source\":\"Api\"}";
  }
}
