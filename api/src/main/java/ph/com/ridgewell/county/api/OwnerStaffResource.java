package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Staff;

/** The owner's staff and the invitations they have sent. The tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerStaffResource {
  @Inject SecurityIdentity identity;
  @Inject Staff staff;

  @Requires(Access.OWNER)
  @GET
  @Path("staff")
  public Views.Staff list() {
    return StaffViews.staff(staff.list(Subjects.of(identity)));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("staff/invitations")
  @APIResponse(
      responseCode = "200",
      description = "The address was already invited: its invitation is renewed",
      content = @Content(schema = @Schema(implementation = Views.StaffInvitation.class)))
  @APIResponse(
      responseCode = "201",
      description = "Invited",
      content = @Content(schema = @Schema(implementation = Views.StaffInvitation.class)))
  public Response invite(@NotNull @Valid Inputs.Invitation input) {
    var invited = staff.invite(Subjects.of(identity), input.canonical());
    return Response.status(invited.renewed() ? 200 : 201)
        .entity(StaffViews.invitation(invited.invitation()))
        .build();
  }

  @Requires(Access.OWNER)
  @DELETE
  @Path("staff/invitations/{id}")
  @APIResponse(responseCode = "204", description = "Cancelled")
  public Response cancel(@PathParam("id") long id) {
    staff.cancel(Subjects.of(identity), id);
    return Response.noContent().build();
  }

  @Requires(Access.OWNER)
  @DELETE
  @Path("staff/{id}")
  @APIResponse(responseCode = "204", description = "Removed")
  public Response remove(@PathParam("id") long id) {
    staff.remove(Subjects.of(identity), id);
    return Response.noContent().build();
  }
}
