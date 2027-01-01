package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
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
}
