package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Invitations;

/**
 * The invitations a signed-in person can claim, and joining one: the only operations that show
 * anything of a business to someone outside it, and only its name. They need a verified token and
 * no business.
 */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class InvitationResource {
  @Inject SecurityIdentity identity;
  @Inject Invitations invitations;

  @Requires(Access.SIGNED_IN)
  @GET
  @Path("invitations")
  public List<Views.OpenInvitation> open() {
    return StaffViews.open(invitations.open(TokenEmails.of(identity)));
  }

  @Requires(Access.SIGNED_IN)
  @POST
  @Path("invitations/{id}/accept")
  @APIResponse(responseCode = "204", description = "Joined")
  public Response accept(@PathParam("id") long id) {
    invitations.accept(Subjects.of(identity), TokenEmails.of(identity), id);
    return Response.noContent().build();
  }
}
