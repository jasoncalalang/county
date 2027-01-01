package ph.com.ridgewell.county.api;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import org.eclipse.microprofile.openapi.annotations.Operation;
import ph.com.ridgewell.county.persistence.OnlineOffers;

/** Paying an order online (ADR 0027). Scope comes from the link's token. */
@Path("/order/{token}/orders/{id}/online-payment")
@Produces("application/json")
public class ResellerPaymentResource {
  @Inject OnlineOffers offers;

  @GET
  @Operation(description = "What can be paid online of an order, and whether a payment is awaited")
  public OnlineViews.OnlineOffer offer(
      @PathParam("token") String token, @PathParam("id") long id) {
    return OnlineViews.offer(offers.of(token, id));
  }
}
