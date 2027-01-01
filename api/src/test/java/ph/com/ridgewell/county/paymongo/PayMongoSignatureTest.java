package ph.com.ridgewell.county.paymongo;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;
import ph.com.ridgewell.county.domain.Secret;

/** Plan PI17, B-J1 (T4, T6): what county takes as said by PayMongo. */
class PayMongoSignatureTest {
  private static final Instant NOW = Instant.parse("2027-01-05T02:00:00Z");
  private static final String SECRET = "whsk_" + "s".repeat(24);
  private static final String BODY = "{\"data\":{\"id\":\"evt_1\",\"say\":\"Piña\"}}";

  private static boolean holds(String header, String body, Mode mode) {
    return PayMongoSignature.holds(
        header, body.getBytes(StandardCharsets.UTF_8), new Secret(SECRET), mode, NOW);
  }

  @Test
  void itHoldsForTheBytesSignedByTheValueOfTheConnectionsMode() {
    for (Mode mode : Mode.values())
      assertTrue(holds(Signed.header(SECRET, mode, NOW, BODY), BODY, mode), mode.wire());
    String t = "" + NOW.getEpochSecond();
    String of = Signed.of(SECRET, t, BODY);
    assertTrue(holds("t=" + t + ", te=, li=" + of, BODY, Mode.LIVE), "with spaces");
    assertTrue(holds("li=" + of + ",t=" + t, BODY, Mode.LIVE), "in another order");
  }

  @Test
  void itFailsForAnythingButThoseBytesThatSecretAndThatMode() {
    String t = "" + NOW.getEpochSecond();
    String of = Signed.of(SECRET, t, BODY);
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("another secret", Signed.header(SECRET + "s", Mode.LIVE, NOW, BODY));
    headers.put("only the test value", Signed.header(SECRET, Mode.TEST, NOW, BODY));
    headers.put("no time", "te=,li=" + of);
    headers.put("another time", "t=" + (NOW.getEpochSecond() - 1) + ",li=" + of);
    headers.put("a time that is none", "t=now,li=" + Signed.of(SECRET, "now", BODY));
    headers.put(
        "a time no clock has",
        "t=" + "9".repeat(30) + ",li=" + Signed.of(SECRET, "9".repeat(30), BODY));
    headers.put("a negative time", "t=-1,li=" + Signed.of(SECRET, "-1", BODY));
    headers.put("no value", "t=" + t + ",te=,li=");
    headers.put("a value that is not hexadecimal", "t=" + t + ",li=" + "z".repeat(64));
    headers.put("half a value", "t=" + t + ",li=" + of.substring(0, 32));
    headers.put("half a digit", "t=" + t + ",li=" + of.substring(1));
    headers.put("no parts", "nonsense");
    headers.put("nothing", "");
    headers.put("no header", null);
    for (var each : headers.entrySet())
      assertFalse(holds(each.getValue(), BODY, Mode.LIVE), each.getKey());
    assertFalse(holds(Signed.header(SECRET, Mode.LIVE, NOW, BODY), BODY, Mode.TEST), "only live");
    assertFalse(
        holds(Signed.header(SECRET, Mode.LIVE, NOW, BODY), BODY.replace('1', '2'), Mode.LIVE),
        "a changed byte");
    assertFalse(
        holds(Signed.header(SECRET, Mode.LIVE, NOW, BODY), BODY + " ", Mode.LIVE), "a byte more");
  }

  @Test
  void aTimeMoreThanFiveMinutesAheadIsRefusedAndNoneIsTooOld() {
    for (var each :
        Map.of(
                Duration.ofSeconds(300), true,
                Duration.ofSeconds(301), false,
                Duration.ofDays(-365), true)
            .entrySet())
      assertTrue(
          each.getValue()
              == holds(
                  Signed.header(SECRET, Mode.LIVE, NOW.plus(each.getKey()), BODY),
                  BODY,
                  Mode.LIVE),
          each.getKey().toString());
  }
}
