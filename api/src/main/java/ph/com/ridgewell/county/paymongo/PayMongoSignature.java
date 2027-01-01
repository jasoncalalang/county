package ph.com.ridgewell.county.paymongo;

import java.time.Instant;
import ph.com.ridgewell.county.domain.OnlineRules.Mode;
import ph.com.ridgewell.county.domain.Secret;

/** Whether an event is PayMongo's own word. */
public final class PayMongoSignature {
  private PayMongoSignature() {}

  public static boolean holds(
      String header, byte[] body, Secret secret, Mode mode, Instant now) {
    throw new UnsupportedOperationException();
  }
}
