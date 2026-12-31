package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Resellers;

/** The owner's resellers and their order links. Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerResellerResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Context UriInfo uri;
  @Inject Resellers resellers;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("resellers")
  public Views.Page<Views.Reseller> resellers(
      @Parameter(
              description = "Rows in the page, 1 to 200",
              schema = @Schema(type = SchemaType.INTEGER, minimum = "1", maximum = "200", defaultValue = "50"))
          @QueryParam("limit")
          String limit,
      @Parameter(description = "The nextCursor of the previous page") @QueryParam("after") String after,
      @Parameter(description = "Find resellers whose name has this text, ignoring case; 1 to 80 characters")
          @QueryParam("q")
          String q) {
    return Cursors.RESELLERS.view(
        resellers.list(subject(), PageParams.read(uri, Cursors.RESELLERS)), ResellerViews::reseller);
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("resellers")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.Reseller.class)))
  public Response reseller(
      @jakarta.validation.constraints.NotNull @Valid BranchInputs.NewReseller input) {
    return Response.status(201)
        .entity(
            ResellerViews.reseller(
                resellers.create(
                    subject(),
                    BranchInputs.named(input.branchId()),
                    input.name(),
                    input.mobile())))
        .build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("resellers/{id}")
  public Views.Reseller reseller(
      @PathParam("id") long id,
      @jakarta.validation.constraints.NotNull @Valid Inputs.Reseller input) {
    return ResellerViews.reseller(resellers.update(subject(), id, input.name(), input.mobile()));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("resellers/{id}/block")
  public Views.Reseller block(@PathParam("id") long id) {
    return ResellerViews.reseller(resellers.block(subject(), id));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("resellers/{id}/unblock")
  public Views.Reseller unblock(@PathParam("id") long id) {
    return ResellerViews.reseller(resellers.unblock(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("resellers/{id}/reissue-link")
  public Views.Reseller reissueLink(@PathParam("id") long id) {
    return ResellerViews.reseller(resellers.reissueLink(subject(), id));
  }
}
