package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.MovementLists;
import ph.com.ridgewell.county.persistence.Stock;
import ph.com.ridgewell.county.persistence.StockLists;
import ph.com.ridgewell.county.persistence.StockTracking;

/** The business's stock on hand (ADR 0023). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerStockResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Context UriInfo uri;
  @Inject Stock stock;
  @Inject StockLists lists;
  @Inject MovementLists movements;
  @Inject StockTracking tracking;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("stock")
  public Views.Page<Views.StockRow> stock(
      @Parameter(
              description = "Rows in the page, 1 to 200",
              schema =
                  @Schema(
                      type = SchemaType.INTEGER,
                      minimum = "1",
                      maximum = "200",
                      defaultValue = "50"))
          @QueryParam("limit")
          String limit,
      @Parameter(description = "The nextCursor of the previous page") @QueryParam("after")
          String after,
      @Parameter(
              description = "true for only the variants to order again",
              schema = @Schema(type = SchemaType.BOOLEAN, enumeration = "true"))
          @QueryParam("low")
          String low,
      @Parameter(
              description = BranchInputs.OF_THE_OPEN,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    var position = PageParams.position(uri, Cursors.STOCK);
    return Cursors.STOCK.view(
        lists.page(subject(), PageParams.branch(uri), PageParams.low(uri), position), StockViews::row);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("products/{id}/stock")
  public Views.ProductStock product(
      @PathParam("id") long id,
      @Parameter(
              description = BranchInputs.OF_THE_OPEN,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    return StockViews.product(lists.product(subject(), id, PageParams.branch(uri)));
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("stock/{variantId}/movements")
  public Views.Page<Views.StockMovement> movements(
      @PathParam("variantId") long variantId,
      @Parameter(
              description = "Rows in the page, 1 to 200",
              schema =
                  @Schema(
                      type = SchemaType.INTEGER,
                      minimum = "1",
                      maximum = "200",
                      defaultValue = "50"))
          @QueryParam("limit")
          String limit,
      @Parameter(description = "The nextCursor of the previous page") @QueryParam("after")
          String after,
      @Parameter(
              description = BranchInputs.OF_THE_OPEN,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    var position = PageParams.position(uri, Cursors.MOVEMENTS);
    return Cursors.MOVEMENTS.view(
        movements.page(subject(), variantId, PageParams.branch(uri), position), StockViews::movement);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("stock/{variantId}/open-orders")
  public Views.OpenOrders openOrders(
      @PathParam("variantId") long variantId,
      @Parameter(
              description = BranchInputs.OF_THE_OPEN,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    return StockViews.openOrders(
        lists.openOrders(subject(), variantId, PageParams.branch(uri)));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/stock-tracking/start")
  public Views.ProductStock start(
      @PathParam("id") long id, @NotNull @Valid Inputs.StockStart input) {
    return StockViews.product(tracking.start(subject(), id, input.toRequests()));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/stock-tracking/stop")
  @APIResponse(
      responseCode = "200",
      content = @Content(schema = @Schema(implementation = Views.ProductStock.class)))
  @APIResponse(responseCode = "409", description = "Its stock is not tracked, or its lots still are")
  public Views.ProductStock stop(@PathParam("id") long id) {
    return StockViews.product(tracking.stop(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("stock/{variantId}/adjustments")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = Views.StockChange.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.StockChange.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "Its stock is not tracked, goods in must name a lot, or the key was used for another"
              + " request")
  public Response adjust(
      @PathParam("variantId") long variantId, @NotNull @Valid Inputs.StockAdjustment input) {
    return moved(
        stock.adjust(
            subject(), variantId, BranchInputs.named(input.branchId()), input.toRequest()));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("stock/{variantId}/counts")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = Views.StockChange.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.StockChange.class)))
  public Response count(
      @PathParam("variantId") long variantId, @NotNull @Valid Inputs.StockCount input) {
    return moved(
        stock.count(
            subject(), variantId, BranchInputs.named(input.branchId()), input.toRequest()));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("stock/{variantId}/reorder-point")
  public Views.StockRow reorderPoint(
      @PathParam("variantId") long variantId, @NotNull @Valid Inputs.ReorderPoint input) {
    return StockViews.row(
        stock.reorderPoint(
            subject(), variantId, BranchInputs.named(input.branchId()), input.reorderPoint()));
  }

  private static Response moved(Stock.Outcome outcome) {
    return Response.status(outcome.replay() ? 200 : 201)
        .entity(StockViews.change(outcome.change()))
        .build();
  }
}
