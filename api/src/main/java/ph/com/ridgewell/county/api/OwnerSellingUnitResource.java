package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.SellingUnits;

/** The units a product is sold by. Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerSellingUnitResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject SellingUnits sellingUnits;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/selling-units")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.SellingUnit.class)))
  public Response sellingUnit(
      @PathParam("id") long id, @NotNull @Valid Inputs.SellingUnit input) {
    return Response.status(201)
        .entity(SellingUnitViews.sellingUnit(sellingUnits.add(subject(), id, input.toRequest())))
        .build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("products/{id}/selling-units/{sellingUnitId}")
  @Operation(
      description =
          "422 on active for a unit that has never had a price, unless active is true: it is"
              + " priced by putting it on sale")
  public Views.SellingUnit sellingUnit(
      @PathParam("id") long id,
      @PathParam("sellingUnitId") long sellingUnitId,
      @NotNull @Valid Inputs.SellingUnitEdit input) {
    return SellingUnitViews.sellingUnit(
        sellingUnits.update(subject(), id, sellingUnitId, input.toRequest()));
  }
}
