package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsRules;

/** What an owner sends of texts to resellers (ADR 0028). {@link SmsRules} judges both. */
public final class SmsInputs {
  private SmsInputs() {}

  public record SemaphoreAccount(
      @NotNull(message = "Enter the API key")
          @Schema(
              implementation = String.class,
              writeOnly = true,
              maxLength = SmsRules.KEY_MAX,
              description = "The API key of the business's own Semaphore account")
          @JsonDeserialize(using = SecretDeserializer.class)
          Secret apiKey,
      @Schema(
              nullable = true,
              maxLength = SmsRules.SENDER_MAX,
              description =
                  "A sender name registered with Semaphore; null or left out for the account's own")
          String senderName) {}
}
