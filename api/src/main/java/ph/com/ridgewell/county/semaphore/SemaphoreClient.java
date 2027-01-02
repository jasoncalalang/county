package ph.com.ridgewell.county.semaphore;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.domain.SmsRules.State;

/** The calls to Semaphore (ADR 0028), each with the key of the business it is for. */
@ApplicationScoped
public class SemaphoreClient {
  @Inject
  SemaphoreClient(
      ObjectMapper json, @ConfigProperty(name = "county.semaphore.api-url") String api) {
    this(json, api, SmsRules.DEADLINE);
  }

  /** Waits this long for a whole answer. */
  SemaphoreClient(ObjectMapper json, String api, Duration deadline) {}

  /**
   * What became of a text.
   *
   * @param ref what Semaphore calls it; null unless it was sent
   */
  public record Receipt(State state, String ref) {}

  /** Sends one text once. */
  public Receipt send(Secret key, String sender, String number, String text) {
    throw new UnsupportedOperationException();
  }
}
