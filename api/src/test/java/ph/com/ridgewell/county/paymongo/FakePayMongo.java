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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * PayMongo for the whole suite, on a free port of this machine, so that no test ever calls the real
 * one. It also gives the run a sealing key, made at random. It answers as PayMongo's own pages say,
 * which is not proof that PayMongo does (plan PI17, 6.3).
 */
@QuarkusTestResource(FakePayMongo.class)
public final class FakePayMongo implements QuarkusTestResourceLifecycleManager {
  /** One for the run: an application started again over the same schema still opens what it sealed. */
  private static final String SEALING_KEY = Base64.getEncoder().encodeToString(random(32));

  /** Where the fake has its payers pay: no machine has the name. */
  public static final String CHECKOUT = "https://checkout.example.test";

  /** A request as it came; the key that makes it the same as another is null for none. */
  public record Call(
      String method, String path, String authorization, String idempotencyKey, String body) {
    /** The operation, such as {@code POST /v1/webhooks}. */
    public String operation() {
      return method + " " + path;
    }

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
    void to(HttpExchange exchange, Call call) throws IOException;
  }

  private record Reply(int status, String json) {}

  private final List<Call> calls = new CopyOnWriteArrayList<>();
  private final List<String> issued = new CopyOnWriteArrayList<>();
  /** The same, by the hook of the endpoint: kept for the run, as county keeps its connections. */
  private final Map<String, String> secrets = new ConcurrentHashMap<>();
  /** What making a session was answered, by the key of the request, as PayMongo keeps it. */
  private final Map<String, Reply> made = new ConcurrentHashMap<>();
  /** A session as PayMongo has it: its status as JSON, and its payments. */
  private record Known(String status, List<String> payments) {}

  private static final Known WAITS = new Known("\"active\"", List.of());

  /** Every session it made, by its id. */
  private final Map<String, Known> known = new ConcurrentHashMap<>();
  /** What an operation is answered whatever it asks. */
  private final Map<String, Reply> instead = new ConcurrentHashMap<>();
  /** What the calls wait for, by the key they came with or the operation. */
  private final Map<String, CountDownLatch> holds = new ConcurrentHashMap<>();
  private final AtomicInteger sessions = new AtomicInteger();
  private volatile Answer next = this::usual;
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
    config.put("county.paymongo.checkout-origin", CHECKOUT);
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
    made.clear();
    instead.clear();
    holds.values().forEach(CountDownLatch::countDown);
    holds.clear();
    next = this::usual;
    stall.countDown();
    stall = new CountDownLatch(1);
  }

  /** Reads every call from now on and sends nothing. */
  public void stallsBeforeItsHeaders() {
    var until = stall;
    next = (exchange, call) -> stall(until);
  }

  /** Sends the headers of every answer from now on, the start of its body, and then nothing. */
  public void stallsInItsBody() {
    var until = stall;
    next =
        (exchange, call) -> {
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, 1000);
          exchange.getResponseBody().write("{\"data\":".getBytes(StandardCharsets.UTF_8));
          exchange.getResponseBody().flush();
          stall(until);
        };
  }

  /** Does what it is asked from now on, and closes every connection without an answer. */
  public void losesItsAnswers() {
    next =
        (exchange, call) -> {
          usually(call);
          exchange.close();
        };
  }

  /** Refuses to make a session from now on, and would say so again for the same key. */
  public void refusesToMake() {
    next =
        (exchange, call) -> {
          var refusal =
              made.computeIfAbsent(
                  call.idempotencyKey(),
                  key -> new Reply(400, "{\"errors\":[{\"detail\":\"words of PayMongo\"}]}"));
          send(exchange, refusal.status(), refusal.json());
        };
  }

  /** Answers as it does when all is well, and remembers what it was asked before. */
  public void answersAgain() {
    instead.clear();
    next = this::usual;
  }

  /** Closes every connection from now on without an answer. */
  public void hangsUp() {
    next = (exchange, call) -> exchange.close();
  }

  /** Sends every call from now on to this address. */
  public void redirectsTo(String address) {
    next =
        (exchange, call) -> {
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
    next = (exchange, call) -> send(exchange, status, json);
  }

  /** Answers this one operation from now on with this, and every other as it does. */
  public void answers(String operation, int status, String json) {
    instead.put(operation, new Reply(status, json));
  }

  /** What came since the last {@link #reset()}, in order. */
  public List<Call> calls() {
    return List.copyOf(calls);
  }

  /** Waits for the first call since the last {@link #reset()}. */
  public void awaitCall() throws InterruptedException {
    awaitCalls(1);
  }

  /** Waits for so many calls since the last {@link #reset()}. */
  public void awaitCalls(int expected) throws InterruptedException {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (calls.size() < expected) {
      if (System.nanoTime() > until)
        throw new AssertionError("PayMongo was called " + calls.size() + " times");
      Thread.sleep(10);
    }
  }

  /** How often it was called when this was so, or as soon as it was called a second time. */
  public int callsOnce(BooleanSupplier done) throws InterruptedException {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (!done.getAsBoolean() && calls.size() < 2 && System.nanoTime() < until) Thread.sleep(10);
    return calls.size();
  }

  /** As if nobody had called it yet; it knows its sessions still. */
  public void forgetsItsCalls() {
    calls.clear();
  }

  /** Has this session with this status, as JSON, and these payments from now on. */
  public void has(String session, String status, String... payments) {
    known.put(session, new Known(status, List.of(payments)));
  }

  /** Does this whenever it has made a session, before it answers. */
  public void onceMade(Runnable work) {
    next =
        (exchange, call) -> {
          var reply = usually(call);
          if (call.operation().equals("POST /v2/checkout_sessions")) work.run();
          send(exchange, reply.status(), reply.json());
        };
  }

  /** Has the calls with this key, or of this operation, wait until the latch is counted down. */
  public CountDownLatch holds(String keyOrOperation) {
    var held = new CountDownLatch(1);
    holds.put(keyOrOperation, held);
    return held;
  }

  /** The signing secret of the endpoint with this hook, whenever it was registered. */
  public String signingSecret(String hook) {
    return secrets.get(hook);
  }

  /** The signing secret of the endpoint registered last. */
  public String signingSecret() {
    return issued.getLast();
  }

  private void answer(HttpExchange exchange) throws IOException {
    try (exchange) {
      var call =
          new Call(
              exchange.getRequestMethod(),
              exchange.getRequestURI().toString(),
              exchange.getRequestHeaders().getFirst("Authorization"),
              exchange.getRequestHeaders().getFirst("Idempotency-Key"),
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      calls.add(call);
      var held = holds.getOrDefault(call.operation(), holds.get(call.key()));
      if (held != null) stall(held);
      next.to(exchange, call);
    }
  }

  private static void send(HttpExchange exchange, int status, String json) throws IOException {
    byte[] body = json.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, body.length);
    exchange.getResponseBody().write(body);
  }

  /** As PayMongo answers when all is well. */
  private void usual(HttpExchange exchange, Call call) throws IOException {
    var reply = usually(call);
    send(exchange, reply.status(), reply.json());
  }

  private Reply usually(Call call) {
    var other = instead.get(call.operation());
    if (other != null) return other;
    return switch (call.operation()) {
      case "POST /v1/webhooks" -> endpoint(call);
      case "POST /v2/checkout_sessions" ->
          made.computeIfAbsent(call.idempotencyKey(), key -> session());
      default -> ofSession(call);
    };
  }

  private static final Pattern OF_SESSION =
      Pattern.compile("(GET|POST) /v1/checkout_sessions/(\\w+?)(/expire)?");

  /** What is asked of a session by its id; whose key asks is no matter. */
  private Reply ofSession(Call call) {
    var asked = OF_SESSION.matcher(call.operation());
    if (!asked.matches() || !known.containsKey(asked.group(2)))
      return new Reply(404, "{\"errors\":[{\"code\":\"resource_not_found\"}]}");
    String id = asked.group(2);
    // Only one that waits for its payment expires; of any other PayMongo refuses it.
    if (call.method().equals("POST") && !known.replace(id, WAITS, new Known("\"expired\"", List.of())))
      return new Reply(400, "{\"errors\":[{\"detail\":\"words of PayMongo\"}]}");
    var now = known.get(id);
    return new Reply(
        200,
        Sessions.read(Sessions.session(id, now.status(), now.payments().toArray(String[]::new))));
  }

  /** A new session that waits for its payment. */
  private Reply session() {
    String id = "cs_fake" + sessions.incrementAndGet();
    known.put(id, WAITS);
    return new Reply(
        200,
        """
        {"data":{"id":"%s","type":"checkout_session","attributes":{
          "checkout_url":"%s/%s","status":"active","payments":[]}}}
        """
            .formatted(id, CHECKOUT, id));
  }

  /** A new endpoint, as the answer to {@code POST /v1/webhooks}, with a signing secret of its own. */
  private Reply endpoint(Call call) {
    issued.add("whsk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(random(18)));
    secrets.put(
        call.body().replaceFirst("(?s).*/webhooks/paymongo/([A-Za-z0-9_-]{22}).*", "$1"),
        issued.getLast());
    return new Reply(
        200,
        """
        {"data":{"id":"hook_%d","type":"webhook","attributes":{"secret_key":"%s","status":"enabled"}}}
        """
            .formatted(issued.size(), issued.getLast()));
  }
}
