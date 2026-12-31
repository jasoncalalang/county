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
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.PurchaseLists;
import ph.com.ridgewell.county.persistence.PurchaseOrders;

/** What the business orders of its suppliers, and what it pays: the owner's alone (plan PI14). */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerPurchaseOrderResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject PurchaseLists lists;
  @Inject PurchaseOrders orders;
  @Context UriInfo uri;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("purchase-orders")
  @Operation(description = "What was ordered of the suppliers, newest first")
  public Views.Page<PurchaseViews.PurchaseOrderRow> orders(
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
      @Parameter(description = "Only those that are draft, ordered, closed or cancelled")
          @QueryParam("status")
          String status) {
    // An empty `status=` arrives as null: hand the service the empty text so it refuses it.
    if (status == null && uri.getQueryParameters().containsKey("status")) status = "";
    return Cursors.PURCHASE_ORDERS.view(
        lists.page(subject(), status, PageParams.position(uri, Cursors.PURCHASE_ORDERS)),
        PurchaseViews::row);
  }

  @Requires(Access.OWNER)
  @POST
  @Path("purchase-orders")
  @APIResponse(
      responseCode = "200",
      description = "The key was used before: the purchase order it made, as it is now",
      content = @Content(schema = @Schema(implementation = PurchaseViews.PurchaseOrder.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = PurchaseViews.PurchaseOrder.class)))
  public Response create(@NotNull @Valid PurchaseInputs.PurchaseOrder input) {
    var outcome =
        orders.create(
            subject(),
            BranchInputs.named(input.branchId()),
            input.toRequest(),
            input.idempotencyKey());
    return Response.status(outcome.replay() ? 200 : 201)
        .entity(PurchaseViews.order(outcome.order()))
        .build();
  }

  @Requires(Access.OWNER)
  @GET
  @Path("purchase-orders/{id}")
  public PurchaseViews.PurchaseOrder one(@PathParam("id") long id) {
    return PurchaseViews.order(lists.one(subject(), id));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("purchase-orders/{id}")
  @Operation(description = "The whole of a draft; what was ordered is never changed, a 409")
  public PurchaseViews.PurchaseOrder edit(
      @PathParam("id") long id, @NotNull @Valid PurchaseInputs.PurchaseOrderEdit input) {
    return PurchaseViews.order(orders.edit(subject(), id, input.toRequest()));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("purchase-orders/{id}/order")
  @Operation(description = "Orders the draft of this revision; another one is a 409")
  public PurchaseViews.PurchaseOrder order(
      @PathParam("id") long id, @NotNull @Valid PurchaseInputs.PurchaseOrderRevision input) {
    return PurchaseViews.order(orders.order(subject(), id, input.shown()));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("purchase-orders/{id}/close")
  @Operation(description = "Nothing more is to come of an ordered one; from another status a 409")
  public PurchaseViews.PurchaseOrder close(@PathParam("id") long id) {
    return PurchaseViews.order(orders.close(subject(), id));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("purchase-orders/{id}/cancel")
  @Operation(description = "Cancels a draft or an ordered one; from another status a 409")
  public PurchaseViews.PurchaseOrder cancel(@PathParam("id") long id) {
    return PurchaseViews.order(orders.cancel(subject(), id));
  }
}
