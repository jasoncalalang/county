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

  /**
   * A text to a reseller, named as they and the order are now. It says neither the number nor the
   * words.
   *
   * @param reason null unless it was skipped
   * @param at when the order was confirmed or cancelled
   */
  public record Message(
      long id,
      SmsRules.Kind kind,
      SmsRules.State state,
      SmsRules.Reason reason,
      Instant at,
      long orderId,
      long orderNumber,
      long resellerId,
      String resellerName) {}
}
