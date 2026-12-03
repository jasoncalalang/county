package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Invitations;

/**
 * The invitations a signed-in person can claim: the only operations that show anything of a
 * business to someone outside it, and only its name. They need a verified token and no business.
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
}
