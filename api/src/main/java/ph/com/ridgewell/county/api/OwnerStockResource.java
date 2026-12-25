package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.StockLists;

/** The business's stock on hand (ADR 0023). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerStockResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject StockLists lists;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("products/{id}/stock")
  public Views.ProductStock product(@PathParam("id") long id) {
    return StockViews.product(lists.product(subject(), id));
  }
}
