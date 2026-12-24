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
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Variants;

/** The variants a product comes in. Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerVariantResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Variants variants;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/variants")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.Variant.class)))
  public Response variant(@PathParam("id") long id, @NotNull @Valid Inputs.NewVariant input) {
    return Response.status(201)
        .entity(CatalogViews.variant(variants.create(subject(), id, input.toRequest())))
        .build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("products/{id}/variants/{variantId}")
  public Views.Variant variant(
      @PathParam("id") long id,
      @PathParam("variantId") long variantId,
      @NotNull @Valid Inputs.Variant input) {
    return CatalogViews.variant(variants.update(subject(), id, variantId, input.toRequest()));
  }
}
