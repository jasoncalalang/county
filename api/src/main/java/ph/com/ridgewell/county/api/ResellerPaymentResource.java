package ph.com.ridgewell.county.api;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import ph.com.ridgewell.county.persistence.OnlineCheckout;
import ph.com.ridgewell.county.persistence.OnlineChecks;
import ph.com.ridgewell.county.persistence.OnlineOffers;

/** Paying an order online (ADR 0027). Scope comes from the link's token. */
@Path("/order/{token}/orders/{id}/online-payment")
@Produces("application/json")
public class ResellerPaymentResource {
  @Inject OnlineCheckout checkout;
  @Inject OnlineChecks checks;
  @Inject OnlineOffers offers;

  @GET
  @Operation(description = "What can be paid online of an order, and whether a payment is awaited")
  public OnlineViews.OnlineOffer offer(
      @PathParam("token") String token, @PathParam("id") long id) {
    return OnlineViews.offer(offers.of(token, id));
  }

  @POST
  @Operation(
      description =
          "Where to pay what the order owes. Asked again, it is the same address while the order"
              + " owes the same. Takes no body")
  @APIResponse(
      responseCode = "200",
      content = @Content(schema = @Schema(implementation = OnlineViews.Checkout.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "The order or its business takes no payment online, or the order was just paid or is being"
              + " paid. The detail says which")
  @APIResponse(
      responseCode = "503",
      description = "Nothing can be paid online right now. It can be tried again")
  public OnlineViews.Checkout start(@PathParam("token") String token, @PathParam("id") long id) {
    return OnlineViews.checkout(checkout.start(token, id));
  }

  @POST
  @Path("check")
  @Operation(
      description =
          "Asks PayMongo for a payment that was started, once in a minute at most, and answers as"
              + " the read does, whatever came of it. Takes no body")
  public OnlineViews.OnlineOffer check(
      @PathParam("token") String token, @PathParam("id") long id) {
    return OnlineViews.offer(checks.byLink(token, id));
  }
}
