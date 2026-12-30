package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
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
}
