package ph.com.ridgewell.county.paymongo;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;
import ph.com.ridgewell.county.domain.Secret;

/**
 * Whether an event is PayMongo's own word (ADR 0027, 7): its header {@code t=<seconds>,te=<test>,
 * li=<live>} holds the HMAC-SHA256 of {@code t.body}, by the secret of the endpoint it was sent to.
 */
public final class PayMongoSignature {
  private static final String HMAC = "HmacSHA256";
  private static final Pattern SECONDS = Pattern.compile("\\d{1,11}");

  private PayMongoSignature() {}

  /**
   * Whether the header signs these bytes with the value of this mode, not from the future. However
   * old it is, it holds: a retry may carry the time of the first try.
   */
  public static boolean holds(
      String header, byte[] body, Secret secret, Mode mode, Instant now) {
    var parts = parts(header);
    String at = parts.getOrDefault("t", "");
    if (!SECONDS.matcher(at).matches()) return false;
    if (Instant.ofEpochSecond(Long.parseLong(at)).isAfter(now.plus(OnlineRules.AHEAD)))
      return false;
    String given =
        parts.getOrDefault(
            switch (mode) {
              case TEST -> "te";
              case LIVE -> "li";
            },
            "");
    return MessageDigest.isEqual(bytes(signature(secret, at, body)), bytes(given));
  }

  /** The parts of the header by name; one without a name is no part. */
  private static Map<String, String> parts(String header) {
    return Arrays.stream((header == null ? "" : header).split(","))
        .map(part -> part.strip().split("=", 2))
        .filter(part -> part.length == 2)
        .collect(Collectors.toMap(part -> part[0], part -> part[1], (first, again) -> first));
  }

  /** What PayMongo would have sent, in hexadecimal. */
  private static String signature(Secret secret, String at, byte[] body) {
    try {
      var mac = Mac.getInstance(HMAC);
      mac.init(new SecretKeySpec(bytes(secret.reveal()), HMAC));
      mac.update(bytes(at + "."));
      return HexFormat.of().formatHex(mac.doFinal(body));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("An event was not checked", e);
    }
  }

  private static byte[] bytes(String text) {
    return text.getBytes(StandardCharsets.UTF_8);
  }
}
