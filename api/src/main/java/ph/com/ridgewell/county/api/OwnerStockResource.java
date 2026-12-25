package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Stock;
import ph.com.ridgewell.county.persistence.StockLists;

/** The business's stock on hand (ADR 0023). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerStockResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Stock stock;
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

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/stock-tracking/start")
  public Views.ProductStock start(
      @PathParam("id") long id, @NotNull @Valid Inputs.StockStart input) {
    return StockViews.product(stock.start(subject(), id, input.toRequests()));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/stock-tracking/stop")
  public Views.ProductStock stop(@PathParam("id") long id) {
    return StockViews.product(stock.stop(subject(), id));
  }
}
