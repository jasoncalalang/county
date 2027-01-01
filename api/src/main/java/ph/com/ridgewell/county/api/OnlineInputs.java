package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.domain.Secret;

/** What an owner sends of online payments (ADR 0027). {@link OnlineRules} judges the key. */
public final class OnlineInputs {
  private OnlineInputs() {}

  public record PayMongoKey(
      @NotNull(message = "Enter the secret key")
          @Schema(
              implementation = String.class,
              writeOnly = true,
              maxLength = OnlineRules.KEY_MAX,
              description = "The secret key of the business's own PayMongo account")
          @JsonDeserialize(using = SecretDeserializer.class)
          Secret secretKey) {}
}
