package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.OnlineConnections;

/** The business's PayMongo account (ADR 0027). The tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerOnlinePaymentResource {
  @Inject SecurityIdentity identity;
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
}
