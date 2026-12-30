package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Catalog;
import ph.com.ridgewell.county.persistence.ProductionRuns;

/** The owner's products and the production run. Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerCatalogResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Context UriInfo uri;
  @Inject Catalog catalog;
  @Inject ProductionRuns productionRuns;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("products")
  public Views.Page<Views.Product> products(
      @Parameter(
              description = "Rows in the page, 1 to 200",
              schema = @Schema(type = SchemaType.INTEGER, minimum = "1", maximum = "200", defaultValue = "50"))
          @QueryParam("limit")
          String limit,
      @Parameter(description = "The nextCursor of the previous page") @QueryParam("after") String after,
      @Parameter(description = "Find products whose name has this text, ignoring case; 1 to 80 characters")
          @QueryParam("q")
          String q) {
    return Cursors.PRODUCTS.view(
        catalog.products(subject(), PageParams.read(uri, Cursors.PRODUCTS)), CatalogViews::product);
  }

  @Requires(Access.OWNER)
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

  @Requires(Access.OWNER)
  @POST
  @Path("products/not-for-sale")
  @Operation(
      description =
          "Creates a product no reseller sees, such as an ingredient: its base unit has no price"
              + " and is retired until it is given one")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.Product.class)))
  public Response notForSale(
      @jakarta.validation.constraints.NotNull @Valid Inputs.NotForSale input) {
    return Response.status(201)
        .entity(CatalogViews.product(catalog.createNotForSale(subject(), input.toRequest())))
        .build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("products/{id}")
  @Operation(
      description =
          "409 for another unit once an order or a quote has a line of the product, one of its"
              + " variants is sold by a bigger unit, its stock has been counted, or a recipe makes or"
              + " uses it")
  public Views.Product product(
      @PathParam("id") long id,
      @jakarta.validation.constraints.NotNull @Valid Inputs.ProductEdit input) {
    return CatalogViews.product(catalog.updateProduct(subject(), id, input.toRequest()));
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("production-run")
  public Views.ProductionRun production(@QueryParam("date") String date) {
    return CatalogViews.productionRun(productionRuns.of(subject(), date));
  }
}
