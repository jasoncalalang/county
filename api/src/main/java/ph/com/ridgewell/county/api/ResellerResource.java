package ph.com.ridgewell.county.api;

import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import java.util.List;
import ph.com.ridgewell.county.persistence.OrderActions;
import ph.com.ridgewell.county.persistence.Orders;
import ph.com.ridgewell.county.persistence.QuoteAnswers;
import ph.com.ridgewell.county.persistence.Quotes;
import ph.com.ridgewell.county.persistence.ResellerCatalog;

@Path("/order/{token}")
@Produces("application/json")
public class ResellerResource {
  @Inject Orders orders;
  @Inject ResellerCatalog catalog;
  @Inject OrderActions actions;
  @Inject Quotes quotes;
  @Inject QuoteAnswers answers;

  @GET
  public Views.Catalog catalog(@PathParam("token") String token) {
    return OrderViews.catalog(catalog.catalog(token));
  }

  @POST
  @Path("orders")
  @Operation(
      description =
          "422 with an error on lines[i].quantity for each line of a product under its minimum, or,"
              + " once every other rule is met, of a product whose stock is tracked and of which"
              + " less is available, on hand and neither expired nor promised; the message says what"
              + " is left")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = Views.Order.class)))
  @APIResponse(
      responseCode = "201",
      description = "Order created",
      content = @Content(schema = @Schema(implementation = Views.Order.class)))
  public Response place(
      @PathParam("token") String token,
      @jakarta.validation.constraints.NotNull @Valid Inputs.Place input) {
    var result = orders.place(token, input.requestedLines(), input.note(), input.idempotencyKey());
    return Response.status(result.replay() ? 200 : 201)
        .entity(OrderViews.order(result.order()))
        .build();
  }

  @GET
  @Path("orders/{id}")
  public Views.Order order(@PathParam("token") String token, @PathParam("id") long id) {
    return OrderViews.order(orders.getPublic(token, id));
  }

  @POST
  @Path("orders/{id}/cancel")
  public Views.Order cancel(@PathParam("token") String token, @PathParam("id") long id) {
    return OrderViews.order(actions.cancelByReseller(token, id));
  }

  @GET
  @Path("quotes")
  public List<Views.QuoteSummary> quotes(@PathParam("token") String token) {
    return QuoteViews.summaries(quotes.open(token));
  }

  @GET
  @Path("quotes/{id}")
  public Views.Quote quote(@PathParam("token") String token, @PathParam("id") long id) {
    return QuoteViews.quote(quotes.getPublic(token, id));
  }

  @POST
  @Path("quotes/{id}/accept")
  @Operation(
      description =
          "422 with an error on lines[i].quantity, by the lines of the quote, for each line of a"
              + " product whose stock is tracked and of which less is available, on hand and neither"
              + " expired nor promised; the quote stays sent")
  @APIResponse(
      responseCode = "200",
      description = "Already accepted: the order this quote placed",
      content = @Content(schema = @Schema(implementation = Views.Order.class)))
  @APIResponse(
      responseCode = "201",
      description = "Order placed at the quoted prices",
      content = @Content(schema = @Schema(implementation = Views.Order.class)))
  public Response accept(
      @PathParam("token") String token,
      @PathParam("id") long id,
      @jakarta.validation.constraints.NotNull @Valid Inputs.AcceptQuote input) {
    var result = answers.accept(token, id, input.idempotencyKey());
    return Response.status(result.replay() ? 200 : 201)
        .entity(OrderViews.order(result.order()))
        .build();
  }

  @POST
  @Path("quotes/{id}/decline")
  public Views.Quote decline(@PathParam("token") String token, @PathParam("id") long id) {
    return QuoteViews.quote(answers.decline(token, id));
  }
}
