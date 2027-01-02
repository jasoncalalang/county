package ph.com.ridgewell.county.domain;

import java.time.Instant;

/** What the services of texts to resellers answer (ADR 0028). No record here holds a secret. */
public final class SmsRecords {
  private SmsRecords() {}

  /**
   * A business's Semaphore account.
   *
   * @param available whether this deployment can keep a key at all
   * @param connected whether there is one that texts can be sent with: not one whose key was lost
   * @param senderName null for the one the account has by itself, and when not connected
   * @param connectedAt null when not connected
   */
  public record Connection(
      boolean available, boolean connected, String senderName, Instant connectedAt) {}
}
