package ph.com.ridgewell.county.semaphore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.ACCOUNT;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.SEND;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.message;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.domain.SmsRules.State;
import ph.com.ridgewell.county.semaphore.SemaphoreClient.Outcome;
import ph.com.ridgewell.county.semaphore.SemaphoreFailure.Kind;

/** What is sent to Semaphore, and what county makes of its answers (plan PI19, C-N1, T13, T22). */
class SemaphoreClientTest {
  private static final Duration DEADLINE = Duration.ofSeconds(1);
  private static final Secret KEY = new Secret(FakeSemaphore.key('k'));
  private static final Outcome UNKNOWN = new Outcome(State.UNKNOWN, null);
  private static final Outcome FAILED = new Outcome(State.FAILED, null);

  private static final FakeSemaphore SEMAPHORE = new FakeSemaphore();
  private static SemaphoreClient client;

  @BeforeAll
  static void start() {
    SEMAPHORE.start();
    client = new SemaphoreClient(new ObjectMapper(), SEMAPHORE.address(), DEADLINE);
  }

  @AfterAll
  static void stop() {
    SEMAPHORE.reset();
    SEMAPHORE.stop();
  }

  @BeforeEach
  void forgetCalls() {
    SEMAPHORE.reset();
  }

  private static Outcome send() {
    return client.send(KEY, null, "639171234567", "Order 1");
  }

  @Test
  void aTextIsAFormWithTheKeyInItsBodyAndASenderOnlyWhenThereIsOne() {
    String text = "Order 12 from Ni\u00F1a & Sons' = 1+1. Total P1,200.00.";

    assertEquals(new Outcome(State.SENT, "1001"), client.send(KEY, "ROSA", "639171234567", text));
    assertEquals(new Outcome(State.SENT, "1002"), client.send(KEY, null, "639171234568", text));

    var calls = SEMAPHORE.calls();
    assertEquals(2, calls.size());
    for (var call : calls) {
      assertEquals(SEND, call.operation());
      assertEquals(null, call.query());
      assertEquals("application/x-www-form-urlencoded", call.contentType());
    }
    assertEquals(
        Map.of(
            "apikey", KEY.reveal(), "number", "639171234567", "message", text, "sendername", "ROSA"),
        calls.getFirst().form());
    assertEquals(
        Map.of("apikey", KEY.reveal(), "number", "639171234568", "message", text),
        calls.getLast().form());
  }

  /** Every answer whose text is not what was expected, and what it was taken for. */
  private static Map<String, Outcome> wrong(Map<String, Outcome> expected, int status) {
    Map<String, Outcome> wrong = new LinkedHashMap<>();
    for (var answer : expected.entrySet()) {
      SEMAPHORE.reset();
      SEMAPHORE.answers(SEND, status, answer.getKey());
      var came = send();
      if (!came.equals(answer.getValue())) wrong.put(answer.getKey(), came);
      assertEquals(1, SEMAPHORE.calls().size(), answer.getKey());
    }
    return wrong;
  }

  @Test
  void onlyAnIdAndAStatusThatIsNotFailedMeanThatItWasSent() {
    Map<String, Outcome> answers = new LinkedHashMap<>();
    for (String status : List.of("Queued", "Pending", "Sent", "queued", "PENDING", "sent"))
      answers.put("[" + message(7, status) + "]", new Outcome(State.SENT, "7"));
    answers.put("[" + message("\"1234567\"", "Sent") + "]", new Outcome(State.SENT, "1234567"));
    answers.put(
        "[" + message("\"" + "9".repeat(40) + "\"", "Sent") + "]",
        new Outcome(State.SENT, "9".repeat(40)));
    answers.put(
        "[" + message(7, "Sent") + "," + message(8, "Failed") + "]", new Outcome(State.SENT, "7"));
    for (String status : List.of("Failed", "failed", "Refunded", "REFUNDED"))
      answers.put("[" + message(7, status) + "]", FAILED);
    for (String unclear :
        List.of(
            "[" + message(7, "Blocked") + "]",
            "[" + message(7, "") + "]",
            "[" + message("null", "Sent") + "]",
            "[" + message("\"\"", "Sent") + "]",
            "[" + message("-7", "Sent") + "]",
            "[" + message("7.5", "Sent") + "]",
            "[" + message("\"7a\"", "Sent") + "]",
            "[" + message("\"" + "9".repeat(41) + "\"", "Sent") + "]",
            "[{\"message_id\":7}]",
            "[{\"message_id\":7,\"status\":1}]",
            message(7, "Sent"),
            "{\"sendername\":[\"The selected sendername is invalid.\"]}",
            "[\"Sent\"]",
            "[]",
            "[",
            "\"Sent\"",
            "<html>Sent</html>",
            "")) answers.put(unclear, UNKNOWN);

    assertEquals(Map.of(), wrong(answers, 200));
  }

  // Semaphore's page says of no status what it means, so none of them says that nothing was sent.
  @Test
  void anAnswerWithAnotherStatusSaysNothingOfTheText() {
    String sent = "[" + message(7, "Sent") + "]";
    for (int status : new int[] {301, 302, 400, 401, 403, 404, 409, 422, 429, 500, 502, 503})
      assertEquals(Map.of(), wrong(Map.of(sent, UNKNOWN), status), "status " + status);
    assertEquals(Map.of(), wrong(Map.of(sent, new Outcome(State.SENT, "7")), 201));
  }

  @Test
  void aTextIsAskedForOnceWhateverHappens() {
    Map<String, Runnable> failures = new LinkedHashMap<>();
    failures.put("a redirect", () -> SEMAPHORE.redirects(SEND));
    failures.put("a hang-up", () -> SEMAPHORE.hangsUp(SEND));
    failures.put("a stall before the headers", () -> SEMAPHORE.stallsBeforeItsHeaders(SEND));
    failures.put("a stall in the body", () -> SEMAPHORE.stallsInItsBody(SEND));
    failures.put(
        "an answer that is too large",
        () ->
            SEMAPHORE.answers(
                SEND, 200, "[" + message(7, "Sent") + "]" + " ".repeat(SmsRules.ANSWER_MAX)));
    for (var failure : failures.entrySet()) {
      SEMAPHORE.reset();
      failure.getValue().run();
      long start = System.nanoTime();

      assertEquals(UNKNOWN, send(), failure.getKey());

      var took = Duration.ofNanos(System.nanoTime() - start);
      assertTrue(took.compareTo(DEADLINE.plusSeconds(2)) < 0, failure.getKey() + " took " + took);
      assertEquals(1, SEMAPHORE.calls().size(), failure.getKey());
    }
  }

  /** What became of the key: null when it was accepted. */
  private static Kind asked() {
    try {
      client.account(KEY);
      return null;
    } catch (SemaphoreFailure e) {
      saysNothingOfTheKeyOrTheAnswer(e);
      return e.kind();
    }
  }

  /** As a log would print it, were one printed. */
  private static void saysNothingOfTheKeyOrTheAnswer(SemaphoreFailure failure) {
    var printed = new StringWriter();
    failure.printStackTrace(new PrintWriter(printed, true));
    for (String secret : List.of("kkkkkkkk", "apikey", "http", "Rosa", "4711"))
      assertFalse(printed.toString().contains(secret), secret);
  }

  @Test
  void aKeyIsAcceptedWhenSemaphoreNamesItsAccount() {
    assertEquals(null, asked());

    var call = SEMAPHORE.calls().getFirst();
    assertEquals(1, SEMAPHORE.calls().size());
    assertEquals(ACCOUNT, call.operation());
    assertEquals(Map.of("apikey", KEY.reveal()), call.asked());

    SEMAPHORE.answers(ACCOUNT, 200, "{\"account_id\":\"4711\",\"account_name\":\"Rosa\"}");
    assertEquals(null, asked());
  }

  @Test
  void aKeyThatSemaphoreKnowsNoAccountOfIsRefused() {
    for (String none :
        List.of(
            "{}",
            "[]",
            "",
            "Rosa",
            "{\"account_id\":null,\"account_name\":\"Rosa\"}",
            "{\"account_id\":\"Rosa\"}",
            "{\"account_id\":\"\"}",
            "{\"account_id\":4711.5}",
            "{\"error\":\"Rosa\"}")) {
      SEMAPHORE.answers(ACCOUNT, 200, none);
      assertEquals(Kind.KEY_REFUSED, asked(), none);
    }
    for (int status : new int[] {401, 403}) {
      SEMAPHORE.answers(ACCOUNT, status, "{\"account_id\":4711}");
      assertEquals(Kind.KEY_REFUSED, asked(), "status " + status);
    }
  }

  @Test
  void anythingElseSaysNothingOfTheKey() {
    Map<String, Runnable> failures = new LinkedHashMap<>();
    for (int status : new int[] {201, 302, 400, 404, 422, 429, 500, 503})
      failures.put(
          "status " + status,
          () -> SEMAPHORE.answers(ACCOUNT, status, "{\"account_id\":4711,\"account_name\":\"Rosa\"}"));
    failures.put("a redirect", () -> SEMAPHORE.redirects(ACCOUNT));
    failures.put("a hang-up", () -> SEMAPHORE.hangsUp(ACCOUNT));
    failures.put("a stall before the headers", () -> SEMAPHORE.stallsBeforeItsHeaders(ACCOUNT));
    failures.put("a stall in the body", () -> SEMAPHORE.stallsInItsBody(ACCOUNT));
    failures.put(
        "an answer that is too large",
        () ->
            SEMAPHORE.answers(
                ACCOUNT, 200, "{\"account_id\":4711}" + " ".repeat(SmsRules.ANSWER_MAX)));
    for (var failure : failures.entrySet()) {
      SEMAPHORE.reset();
      failure.getValue().run();
      long start = System.nanoTime();

      assertEquals(Kind.UNAVAILABLE, asked(), failure.getKey());

      var took = Duration.ofNanos(System.nanoTime() - start);
      assertTrue(took.compareTo(DEADLINE.plusSeconds(2)) < 0, failure.getKey() + " took " + took);
      assertTrue(
          SEMAPHORE.calls().stream().allMatch(call -> call.operation().equals(ACCOUNT)),
          failure.getKey() + " led elsewhere");
    }
  }

  @Test
  void whenNobodyAnswersItIsNotKnown() {
    var gone = new FakeSemaphore();
    gone.start();
    String nobody = gone.address();
    gone.stop();
    assertEquals(
        UNKNOWN,
        new SemaphoreClient(new ObjectMapper(), nobody, DEADLINE)
            .send(KEY, null, "639171234567", "Order 1"));
  }
}
