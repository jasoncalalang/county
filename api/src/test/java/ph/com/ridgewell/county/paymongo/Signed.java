package ph.com.ridgewell.county.paymongo;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;

/** Signs an event as PayMongo's pages say it does, by code that is not county's. */
public final class Signed {
  private Signed() {}

  /** The {@code Paymongo-Signature} of a body sent at this moment, for an endpoint of this mode. */
  public static String header(String secret, Mode mode, Instant at, String body) {
    String t = "" + at.getEpochSecond();
    String of = of(secret, t, body);
    return mode == Mode.LIVE ? "t=" + t + ",te=,li=" + of : "t=" + t + ",te=" + of + ",li=";
  }

  /** HMAC-SHA256 of {@code t.body}, in hexadecimal. */
  static String of(String secret, String t, String body) {
    try {
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return HexFormat.of()
          .formatHex(mac.doFinal((t + "." + body).getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new AssertionError(e);
    }
  }
}
