package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** What a member sends of notifications (ADR 0028). */
public final class NotificationInputs {
  private NotificationInputs() {}

  private static final String UP_TO = "Use the id of a notification";

  /** That the member has read everything up to this one. */
  public record ReadUpTo(
      @NotNull(message = UP_TO)
          @Positive(message = UP_TO)
          @Schema(description = "The id of the newest notification that was read")
          @JsonDeserialize(using = BranchInputs.Id.class)
          Long upTo) {}

  /** Whether the member wants what happens by email. To whom it goes is not theirs to say. */
  public record EmailWanted(
      @NotNull(message = TRUE_OR_FALSE) @JsonDeserialize(using = TrueOrFalse.class)
          Boolean email) {}

  private static final String TRUE_OR_FALSE = "Enter true or false";

  /** True or false and nothing else. Jackson's own reading takes 1 and "true" for it too. */
  static class TrueOrFalse extends StdScalarDeserializer<Boolean> {
    TrueOrFalse() {
      super(Boolean.class);
    }

    @Override
    public Boolean deserialize(JsonParser json, DeserializationContext context)
        throws IOException {
      if (json.currentToken().isBoolean()) return json.getBooleanValue();
      return (Boolean) context.handleUnexpectedToken(Boolean.class, json);
    }
  }
}
