package ph.com.ridgewell.county.paymongo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;
import ph.com.ridgewell.county.domain.OnlineRecords.Arrival;
import ph.com.ridgewell.county.domain.OnlineRecords.Kind;
import ph.com.ridgewell.county.domain.OnlineRecords.Reading;
import ph.com.ridgewell.county.domain.OnlineRules;

/**
 * What county reads of PayMongo's bodies (ADR 0027, 11), and nothing else of them: they also hold
 * the payer's name, email and phone. Nothing is guessed: what is not as PayMongo's pages say is not
 * understood.
 */
public final class PayMongoJson {
  /** The event of a checkout session that was paid: the one county asks for. */
  static final String PAID = "checkout_session.payment.paid";

  /** What an id of PayMongo's may be, for county to keep or send it. */
  static final Pattern ID = Pattern.compile("[A-Za-z0-9_]{1,60}");

  private static final Pattern CHANNEL = Pattern.compile("[a-z0-9_]{1,20}");
  private static final Reading NOT_UNDERSTOOD = new Reading(Kind.NOT_UNDERSTOOD, null);
  private static final ObjectMapper JSON = new ObjectMapper();

  private PayMongoJson() {}

  /** What an event is about. */
  public enum Topic {
    /** A session was paid: the event has its id and its reading. */
    PAID_SESSION,
    /** Something county did not ask to be told. */
    ANOTHER,
    /** It names no type, or no session: county does not know its shape. */
    UNNAMED
  }

  /** An event of PayMongo's; the session and its reading are null unless it is of a paid one. */
  public record Event(Topic topic, String sessionId, Reading reading) {}

  /** An event in either of the two shapes PayMongo's pages show. */
  public static Event event(byte[] body) {
    JsonNode data;
    try {
      data = JSON.readTree(body).path("data");
    } catch (IOException e) {
      return new Event(Topic.UNNAMED, null, null);
    }
    var envelope = data.path("attributes");
    boolean enveloped = envelope.has("type") || "event".equals(data.path("type").textValue());
    var told = enveloped ? envelope : data;
    var type = told.path("type");
    if (type.isTextual() && !type.textValue().equals(PAID))
      return new Event(Topic.ANOTHER, null, null);
    var session = told.path("data");
    String id = text(session.path("id"), ID);
    if (!type.isTextual() || id == null) return new Event(Topic.UNNAMED, null, null);
    return new Event(Topic.PAID_SESSION, id, of(session));
  }

  /** What the answer to a read says of its session. */
  static Reading reading(JsonNode answer) {
    return of(answer.path("data"));
  }

  /** A paid payment first, whatever the status: money that came is never taken for none. */
  private static Reading of(JsonNode session) {
    var attributes = session.path("attributes");
    var paid =
        StreamSupport.stream(attributes.path("payments").spliterator(), false)
            .filter(payment -> "paid".equals(payment.at("/attributes/status").textValue()))
            .findFirst();
    if (paid.isPresent()) return arrival(paid.get());
    String status = attributes.path("status").textValue();
    if ("active".equals(status)) return new Reading(Kind.ACTIVE, null);
    if ("expired".equals(status)) return new Reading(Kind.EXPIRED, null);
    return NOT_UNDERSTOOD;
  }

  private static Reading arrival(JsonNode payment) {
    var attributes = payment.path("attributes");
    var centavos = attributes.path("amount");
    if (!"PHP".equals(attributes.path("currency").textValue())
        || !centavos.isIntegralNumber()
        || !centavos.canConvertToLong()) return NOT_UNDERSTOOD;
    String id = text(payment.path("id"), ID);
    try {
      return new Reading(
          Kind.PAID,
          new Arrival(
              id == null ? "" : id,
              OnlineRules.pesos(centavos.longValue()),
              text(attributes.at("/source/type"), CHANNEL)));
    } catch (IllegalArgumentException e) {
      return NOT_UNDERSTOOD;
    }
  }

  /** Text of this form, or null: another is dropped, not kept in part. */
  private static String text(JsonNode value, Pattern form) {
    return value.isTextual() && form.matcher(value.textValue()).matches()
        ? value.textValue()
        : null;
  }
}
