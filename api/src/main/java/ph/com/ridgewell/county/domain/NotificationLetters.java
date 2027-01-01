package ph.com.ridgewell.county.domain;

import java.time.LocalDate;
import ph.com.ridgewell.county.domain.NotificationRules.Kind;

/**
 * The words of an email to a member (ADR 0028). It is made of constants, numbers, a date and the
 * deployment's own address, and of nothing that anybody typed: so nothing typed can become a header
 * or markup, and no mailbox outside county holds a reseller's data.
 */
public final class NotificationLetters {
  private NotificationLetters() {}

  /** An email: one line, and plain text. */
  public record Letter(String subject, String text) {}

  /**
   * The letter of something that happened.
   *
   * @param number of the order, or of the quote that was answered
   * @param deliveryDate of the order; null for a declined quote, which has none
   * @param id of what the number is of
   * @param publicUrl where the dashboard is, with no slash at its end
   */
  public static Letter letter(
      Kind kind, long number, LocalDate deliveryDate, long id, String publicUrl) {
    String order = "/orders/" + id;
    String quote = "/quotes/" + id;
    return switch (kind) {
      case ORDER_PLACED ->
          of(
              "New order " + number,
              "A reseller placed order " + number + ", for delivery on " + deliveryDate + ".",
              publicUrl,
              order);
      case ORDER_CANCELLED ->
          of(
              "Order " + number + " cancelled",
              "A reseller cancelled order "
                  + number
                  + ", which was for delivery on "
                  + deliveryDate
                  + ".",
              publicUrl,
              order);
      case QUOTE_ACCEPTED ->
          of(
              "Quote " + number + " accepted",
              "A reseller accepted quote "
                  + number
                  + ". Its order is for delivery on "
                  + deliveryDate
                  + ".",
              publicUrl,
              quote);
      case QUOTE_DECLINED ->
          of(
              "Quote " + number + " declined",
              "A reseller declined quote " + number + ".",
              publicUrl,
              quote);
      case DISCREPANCY_REPORTED ->
          of(
              "Problem with the delivery of order " + number,
              "A reseller reported a problem with the delivery of order "
                  + number
                  + ", of "
                  + deliveryDate
                  + ".",
              publicUrl,
              order);
      case PAID_ONLINE ->
          of(
              "Online payment for order " + number,
              "An online payment came in for order "
                  + number
                  + ", for delivery on "
                  + deliveryDate
                  + ".",
              publicUrl,
              order);
    };
  }

  private static Letter of(String subject, String happened, String publicUrl, String page) {
    return new Letter(
        subject,
        happened
            + "\n\n"
            + publicUrl
            + page
            + "\n\nYou get this because email is on for you in county. Turn it off: "
            + publicUrl
            + "/notifications\n");
  }
}
