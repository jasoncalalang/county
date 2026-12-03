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
      @QueryParam("status") String status) {
    if (date == null && uri.getQueryParameters().containsKey("date"))
      throw Problem.field("date", "Enter a date such as 2026-11-05");
    // An empty `status=` arrives as null: hand the service the empty text so it refuses it.
    if (status == null && uri.getQueryParameters().containsKey("status")) status = "";
    return Cursors.ORDERS.view(
        lists.page(subject(), date, status, PageParams.read(uri, Cursors.ORDERS)),
        OrderViews::summary);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("orders/counts")
  public Views.OrderCounts counts(@QueryParam("date") String date) {
    if (date == null && uri.getQueryParameters().containsKey("date"))
      throw Problem.field("date", "Enter a date such as 2026-11-05");
    return OrderViews.counts(lists.counts(subject(), date));
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("orders/{id}")
  public Views.Order order(@PathParam("id") long id) {
    return OrderViews.order(orders.get(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/confirm")
  public Views.Order confirm(@PathParam("id") long id) {
    return OrderViews.order(actions.confirm(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/cancel")
  public Views.Order cancel(@PathParam("id") long id) {
    return OrderViews.order(actions.cancelByOwner(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/deliver")
  public Views.Order deliver(
      @PathParam("id") long id,
      @jakarta.validation.constraints.NotNull @Valid Inputs.Deliver input) {
    return OrderViews.order(actions.deliver(subject(), id, input.paid()));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/mark-paid")
  public Views.Order paid(@PathParam("id") long id) {
    return OrderViews.order(actions.markPaid(subject(), id));
  }
}
