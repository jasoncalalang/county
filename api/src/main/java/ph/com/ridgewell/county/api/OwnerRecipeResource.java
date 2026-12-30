package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Recipes;

/** What a variant is made of (plan PI13). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerRecipeResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Recipes recipes;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("products/{id}/variants/{variantId}/recipe")
  public Views.Recipe recipe(@PathParam("id") long id, @PathParam("variantId") long variantId) {
    return RecipeViews.recipe(recipes.of(subject(), id, variantId));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("products/{id}/variants/{variantId}/recipe")
  @Operation(description = "The whole recipe: it replaces the yield and every line")
  public Views.Recipe save(
      @PathParam("id") long id,
      @PathParam("variantId") long variantId,
      @NotNull @Valid Inputs.Recipe input) {
    return RecipeViews.recipe(recipes.save(subject(), id, variantId, input.toRequest()));
  }

  @Requires(Access.OWNER)
  @DELETE
  @Path("products/{id}/variants/{variantId}/recipe")
  @APIResponse(responseCode = "204", description = "No Content, also when there was none")
  public Response remove(@PathParam("id") long id, @PathParam("variantId") long variantId) {
    recipes.remove(subject(), id, variantId);
    return Response.noContent().build();
  }
}
