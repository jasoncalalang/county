package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Units;

/** The business's own units. Only the owner sees the list; tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerUnitResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Units units;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("units")
  public List<Views.Unit> units() {
    return units.list(subject()).stream().map(UnitViews::unit).toList();
  }

  @Requires(Access.OWNER)
  @POST
  @Path("units")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.Unit.class)))
  public Response unit(@NotNull @Valid Inputs.Unit input) {
    return Response.status(201)
        .entity(UnitViews.unit(units.create(subject(), input.toRequest())))
        .build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("units/{id}")
  public Views.Unit unit(@PathParam("id") long id, @NotNull @Valid Inputs.UnitEdit input) {
    return UnitViews.unit(units.update(subject(), id, input.toRequest()));
  }
}
