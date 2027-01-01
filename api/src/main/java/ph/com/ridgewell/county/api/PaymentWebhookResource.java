package ph.com.ridgewell.county.api;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.Map;
import org.eclipse.microprofile.openapi.annotations.Operation;
import ph.com.ridgewell.county.persistence.OnlineEvents;

/**
 * Where PayMongo tells what was paid (ADR 0027, 7): the one operation that is open to anyone. The
 * hook says whose event it is.
 */
@Path("webhooks/paymongo/{hook}")
@Produces("application/json")
public class PaymentWebhookResource {
  @Inject OnlineEvents events;

  @POST
  @Consumes(MediaType.WILDCARD)
  @Operation(description = "PayMongo's events of a business's account, and nobody else's")
  public Map<String, String> received(@PathParam("hook") String hook, byte[] body) {
    events.received(hook, body);
    return Map.of();
  }
}
