package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.LotLists;
import ph.com.ridgewell.county.persistence.LotTracking;

/** The lots of the business's stock (ADR 0025). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerLotResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject LotLists lists;
  @Inject LotTracking tracking;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/lot-tracking/start")
  public Views.ProductStock start(@PathParam("id") long id) {
    return StockViews.product(tracking.start(subject(), id));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/lot-tracking/stop")
  public Views.ProductStock stop(@PathParam("id") long id) {
    return StockViews.product(tracking.stop(subject(), id));
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("stock/{variantId}/lots")
  public Views.Lots lots(@PathParam("variantId") long variantId) {
    return LotViews.lots(lists.ofVariant(subject(), variantId));
  }
}
