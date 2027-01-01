package ph.com.ridgewell.county.paymongo;

import com.fasterxml.jackson.databind.JsonNode;
import ph.com.ridgewell.county.domain.OnlineRecords.Reading;

/** What county reads of PayMongo's bodies. */
public final class PayMongoJson {
  private PayMongoJson() {}

  /** What an event is about. */
  public enum Topic {
    PAID_SESSION,
    ANOTHER,
    UNNAMED
  }

  /** An event of PayMongo's. */
  public record Event(Topic topic, String sessionId, Reading reading) {}

  public static Event event(byte[] body) {
    throw new UnsupportedOperationException();
  }

  static Reading reading(JsonNode answer) {
    throw new UnsupportedOperationException();
  }
}
