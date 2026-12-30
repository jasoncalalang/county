package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.LotLists;

/** The lots of the business's stock (ADR 0025). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerLotResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject LotLists lists;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("stock/{variantId}/lots")
  public Views.Lots lots(@PathParam("variantId") long variantId) {
    return LotViews.lots(lists.ofVariant(subject(), variantId));
  }
}
