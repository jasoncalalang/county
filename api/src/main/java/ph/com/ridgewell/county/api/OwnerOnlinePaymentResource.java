package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.OnlineChecks;
import ph.com.ridgewell.county.persistence.OnlineConnections;

/**
 * The business's PayMongo account, and what is asked of it (ADR 0027). The tenant comes from the
 * verified subject.
 */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerOnlinePaymentResource {
  @Inject SecurityIdentity identity;
  @Inject OnlineChecks checks;
  @Inject OnlineConnections connections;

  @Requires(Access.OWNER)
  @GET
  @Path("settings/online-payments")
  public OnlineViews.OnlinePayments status() {
    return OnlineViews.payments(connections.status(Subjects.of(identity)));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("settings/online-payments")
  public OnlineViews.OnlinePayments connect(@NotNull @Valid OnlineInputs.PayMongoKey input) {
    return OnlineViews.payments(
        connections.connect(Subjects.of(identity), input.secretKey()));
  }

  @Requires(Access.OWNER)
  @DELETE
  @Path("settings/online-payments")
  public OnlineViews.OnlinePayments disconnect() {
    return OnlineViews.payments(connections.disconnect(Subjects.of(identity)));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/online-payment/check")
  @Operation(
      description =
          "Asks PayMongo for the payment that the reseller of an order started, and answers the"
              + " order as it then is. Takes no body")
  @APIResponse(
      responseCode = "200",
      content = @Content(schema = @Schema(implementation = BranchViews.OwnerOrder.class)))
  @APIResponse(
      responseCode = "409",
      description = "PayMongo was asked less than a minute ago, or cannot know of this payment")
  @APIResponse(
      responseCode = "503",
      description = "PayMongo did not answer, or not in a way that county understands")
  public BranchViews.OwnerOrder check(@PathParam("id") long id) {
    return OrderViews.ownerOrder(checks.byMember(Subjects.of(identity), id));
  }
}
