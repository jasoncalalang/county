package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.OrderActions;
import ph.com.ridgewell.county.persistence.OrderLists;
import ph.com.ridgewell.county.persistence.Orders;

/** The owner's orders: list, detail and the actions. Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerOrderResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @jakarta.ws.rs.core.Context jakarta.ws.rs.core.UriInfo uri;
  @Inject Orders orders;
  @Inject OrderLists lists;
  @Inject OrderActions actions;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("orders")
  public Views.Page<Views.OrderSummary> orders(
      @Parameter(
              description = "Rows in the page, 1 to 200",
              schema = @Schema(type = SchemaType.INTEGER, minimum = "1", maximum = "200", defaultValue = "50"))
          @QueryParam("limit")
          String limit,
      @Parameter(description = "The nextCursor of the previous page") @QueryParam("after") String after,
      @Parameter(
              description =
                  "Find the orders of resellers whose name has this text, ignoring case, or the order"
                      + " with this number (12 or #12); 1 to 80 characters")
          @QueryParam("q")
          String q,
      @QueryParam("date") String date,
      @QueryParam("status") String status,
      @Parameter(
              description = BranchInputs.OF_EVERY,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    if (date == null && uri.getQueryParameters().containsKey("date"))
      throw Problem.field("date", "Enter a date such as 2026-11-05");
    // An empty `status=` arrives as null: hand the service the empty text so it refuses it.
    if (status == null && uri.getQueryParameters().containsKey("status")) status = "";
    return Cursors.ORDERS.view(
        lists.page(
            subject(),
            date,
            status,
            PageParams.branch(uri),
            PageParams.read(uri, Cursors.ORDERS)),
        OrderViews::summary);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("orders/counts")
  public Views.OrderCounts counts(
      @QueryParam("date") String date,
      @Parameter(
              description = BranchInputs.OF_EVERY,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    if (date == null && uri.getQueryParameters().containsKey("date"))
      throw Problem.field("date", "Enter a date such as 2026-11-05");
    return OrderViews.counts(lists.counts(subject(), date, PageParams.branch(uri)));
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("orders/{id}")
  public BranchViews.OwnerOrder order(@PathParam("id") long id) {
    return OrderViews.ownerOrder(orders.get(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/confirm")
  public BranchViews.OwnerOrder confirm(@PathParam("id") long id) {
    return OrderViews.ownerOrder(actions.confirm(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/cancel")
  public BranchViews.OwnerOrder cancel(@PathParam("id") long id) {
    return OrderViews.ownerOrder(actions.cancelByOwner(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/deliver")
  public BranchViews.OwnerOrder deliver(
      @PathParam("id") long id,
      @jakarta.validation.constraints.NotNull @Valid Inputs.Deliver input) {
    return OrderViews.ownerOrder(actions.deliver(subject(), id, input.paid()));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/mark-paid")
  public BranchViews.OwnerOrder paid(@PathParam("id") long id) {
    return OrderViews.ownerOrder(actions.markPaid(subject(), id));
  }
}
