package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.persistence.Catalog;
import ph.com.ridgewell.county.persistence.Orders;

/** The owner's products and the production run. Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerCatalogResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Catalog catalog;
  @Inject Orders orders;

  private String subject() {
    return Subjects.of(identity);
  }

  @GET
  @Path("products")
  public List<Views.Product> products() {
    return CatalogViews.products(catalog.products(subject()));
  }

  @POST
  @Path("products")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.Product.class)))
  public Response product(@jakarta.validation.constraints.NotNull @Valid Inputs.Product input) {
    return Response.status(201)
        .entity(CatalogViews.product(catalog.createProduct(subject(), input.toRequest())))
        .build();
  }

  @PUT
  @Path("products/{id}")
  public Views.Product product(
      @PathParam("id") long id,
      @jakarta.validation.constraints.NotNull @Valid Inputs.Product input) {
    return CatalogViews.product(catalog.updateProduct(subject(), id, input.toRequest()));
  }

  @GET
  @Path("production-run")
  public Views.ProductionRun production(@QueryParam("date") String date) {
    return CatalogViews.productionRun(orders.production(subject(), date));
  }
}
