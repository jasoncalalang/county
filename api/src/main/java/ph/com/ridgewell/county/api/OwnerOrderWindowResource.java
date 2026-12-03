package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.OrderWindows;

/** The owner's ordering hours and closed days. The tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerOrderWindowResource {
  @Inject SecurityIdentity identity;
  @Inject OrderWindows orderWindows;

  @Requires(Access.OWNER)
  @PUT
  @Path("settings/order-window")
  public Views.Business save(@NotNull @Valid Inputs.OrderWindow input) {
    return BusinessViews.business(orderWindows.save(Subjects.of(identity), input.toRequest()));
  }
}
