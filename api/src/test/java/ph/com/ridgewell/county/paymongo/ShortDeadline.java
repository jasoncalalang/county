package ph.com.ridgewell.county.paymongo;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Priority;
import jakarta.enterprise.inject.Alternative;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.time.Duration;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Gives the tests a client that waits less for the fake than it does for PayMongo. */
@Singleton
public class ShortDeadline {
  public static final Duration DEADLINE = Duration.ofSeconds(3);

  @Produces
  @Singleton
  @Alternative
  @Priority(1)
  PayMongoClient client(
      ObjectMapper json, @ConfigProperty(name = "county.paymongo.api-url") String api) {
    return new PayMongoClient(json, api, DEADLINE);
  }
}
