package ph.com.ridgewell.county.api;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.Map;
import org.eclipse.microprofile.openapi.annotations.Operation;
import ph.com.ridgewell.county.domain.OnlineRules;
import ph.com.ridgewell.county.persistence.OnlineEvents;

/**
 * Where PayMongo tells what was paid (ADR 0027, 7): the one operation that is open to anyone. The
 * hook says whose event it is, and the signature over the very bytes that it is PayMongo's.
 */
@Path("webhooks/paymongo/{hook}")
@Produces("application/json")
public class PaymentWebhookResource {
  @Inject OnlineEvents events;

  @POST
  @Consumes(MediaType.WILDCARD)
  @Operation(description = "PayMongo's events of a business's account, and nobody else's")
  public Map<String, String> received(
      @PathParam("hook") String hook,
      @HeaderParam("Paymongo-Signature") String signature,
      byte[] body) {
    if (body.length > OnlineRules.BODY_MAX)
      throw new Problem(413, "An event holds at most 256 KiB");
    events.received(hook, signature, body);
    return Map.of();
  }
}
