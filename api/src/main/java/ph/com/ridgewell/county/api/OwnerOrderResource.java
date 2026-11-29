package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.persistence.OrderActions;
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
  @Inject OrderActions actions;

  private String subject() {
    return Subjects.of(identity);
  }

  @GET
  @Path("orders")
  public List<Views.OrderSummary> orders(
      @QueryParam("date") String date, @QueryParam("status") String status) {
    if (date == null && uri.getQueryParameters().containsKey("date"))
      throw Problem.field("date", "Enter a date such as 2026-11-05");
    // An empty `status=` arrives as null: hand the service the empty text so it refuses it.
    if (status == null && uri.getQueryParameters().containsKey("status")) status = "";
    return OrderViews.summaries(orders.list(subject(), date, status));
  }

  @GET
  @Path("orders/{id}")
  public Views.Order order(@PathParam("id") long id) {
    return OrderViews.order(orders.get(subject(), id));
  }

  @POST
  @Path("orders/{id}/confirm")
  public Views.Order confirm(@PathParam("id") long id) {
    return OrderViews.order(actions.confirm(subject(), id));
  }

  @POST
  @Path("orders/{id}/cancel")
  public Views.Order cancel(@PathParam("id") long id) {
    return OrderViews.order(actions.cancelByOwner(subject(), id));
  }

  @POST
  @Path("orders/{id}/deliver")
  public Views.Order deliver(
      @PathParam("id") long id,
      @jakarta.validation.constraints.NotNull @Valid Inputs.Deliver input) {
    return OrderViews.order(actions.deliver(subject(), id, input.paid()));
  }

  @POST
  @Path("orders/{id}/mark-paid")
  public Views.Order paid(@PathParam("id") long id) {
    return OrderViews.order(actions.markPaid(subject(), id));
  }
}
