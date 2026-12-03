package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Accounts;

@Path("/")
@Authenticated
@Tag(name = "Owner Resource")
@Produces("application/json")
public class AccountResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Accounts accounts;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.SIGNED_IN)
  @GET
  @Path("me")
  public Views.Me me() {
    String subject = subject();
    var jwt = (JsonWebToken) identity.getPrincipal();
    return BusinessViews.me(accounts.me(subject, jwt.getClaim("name"), jwt.getClaim("email")));
  }

  @Requires(Access.SIGNED_IN)
  @POST
  @Path("tenants")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.Business.class)))
  public Response create(@jakarta.validation.constraints.NotNull @Valid Inputs.Business input) {
    return Response.status(201)
        .entity(BusinessViews.business(accounts.create(subject(), input.toSettings())))
        .build();
  }
}
