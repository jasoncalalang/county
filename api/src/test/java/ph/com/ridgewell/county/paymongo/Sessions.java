package ph.com.ridgewell.county.paymongo;

/**
 * Checkout sessions and the events that tell they were paid, as PayMongo's pages show them, with
 * the payer's name, email and phone, which county has no use for.
 */
public final class Sessions {
  private Sessions() {}

  public static final String PAID = "checkout_session.payment.paid";

  /** Who paid, in the body of every event here. */
  public static final String PAYER =
      "\"billing\":{\"name\":\"Nenita Umali\",\"email\":\"nenita.umali@example.test\","
          + "\"phone\":\"09179998877\"}";

  /** The id of the payment that the sessions here hold. */
  public static String paymentOf(String session) {
    return session.replaceFirst("^cs_", "pay_");
  }

  /** A payment with these fields, each as JSON; a null one is left out. */
  public static String payment(
      String id, String status, String amount, String currency, String source) {
    return "{"
        + (id == null ? "" : "\"id\":" + id + ",")
        + "\"type\":\"payment\",\"attributes\":{"
        + (status == null ? "" : "\"status\":" + status + ",")
        + (amount == null ? "" : "\"amount\":" + amount + ",")
        + (currency == null ? "" : "\"currency\":" + currency + ",")
        + (source == null ? "" : "\"source\":" + source + ",")
        + "\"fee\":1900,\"net_amount\":98100,"
        + PAYER
        + "}}";
  }

  /** A payment by QR Ph of so many centavos into this session. */
  public static String paid(String session, long centavos) {
    return payment(
        "\"" + paymentOf(session) + "\"",
        "\"paid\"",
        "" + centavos,
        "\"PHP\"",
        "{\"id\":\"src_1\",\"type\":\"qrph\"}");
  }

  /** A session with this status, as JSON or null for none, and these payments. */
  public static String session(String id, String status, String... payments) {
    return "{\"id\":\""
        + id
        + "\",\"type\":\"checkout_session\",\"attributes\":{"
        + (status == null ? "" : "\"status\":" + status + ",")
        + PAYER
        + ",\"payments\":["
        + String.join(",", payments)
        + "]}}";
  }

  /** A session as a read answers it. */
  public static String read(String session) {
    return "{\"data\":" + session + "}";
  }

  /** An event of this type in the shape of PayMongo's Events page, with an id of its own. */
  public static String envelope(String type, String session) {
    return "{\"data\":{\"id\":\"evt_1\",\"type\":\"event\",\"attributes\":{\"type\":\""
        + type
        + "\",\"livemode\":false,\"data\":"
        + session
        + "}}}";
  }

  /** The same in the shape of its Hosted Checkout page, which has no id of the event. */
  public static String flat(String type, String session) {
    return "{\"data\":{\"type\":\"" + type + "\",\"data\":" + session + "}}";
  }
}
