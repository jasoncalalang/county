package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.QuoteLists;
import ph.com.ridgewell.county.persistence.Quotes;

/** The owner's quotes. Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerQuoteResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @jakarta.ws.rs.core.Context jakarta.ws.rs.core.UriInfo uri;
  @Inject Quotes quotes;
  @Inject QuoteLists lists;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("quotes")
  public Views.Page<Views.QuoteSummary> quotes(
      @Parameter(
              description = "Rows in the page, 1 to 200",
              schema = @Schema(type = SchemaType.INTEGER, minimum = "1", maximum = "200", defaultValue = "50"))
          @QueryParam("limit")
          String limit,
      @Parameter(description = "The nextCursor of the previous page") @QueryParam("after") String after,
      @Parameter(
              description =
                  "Find the quotes of resellers whose name has this text, ignoring case, or the quote"
                      + " with this number (7, Q7 or #Q7); 1 to 80 characters")
          @QueryParam("q")
          String q,
      @QueryParam("status") String status,
      @QueryParam("resellerId") String resellerId) {
    // An empty `status=` arrives as null: hand the service the empty text so it refuses it.
    if (status == null && uri.getQueryParameters().containsKey("status")) status = "";
    return Cursors.QUOTES.view(
        lists.page(subject(), status, resellerId, PageParams.read(uri, Cursors.QUOTES)),
        QuoteViews::summary);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("quotes/counts")
  public Views.QuoteCounts counts() {
    return QuoteViews.counts(lists.counts(subject()));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("quotes")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.Quote.class)))
  public Response quote(@jakarta.validation.constraints.NotNull @Valid Inputs.Quote input) {
    return Response.status(201)
        .entity(
            QuoteViews.quote(
                quotes.create(
                    subject(),
                    input.resellerId(),
                    input.requestedLines(),
                    input.note(),
                    input.expiresOn())))
        .build();
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("quotes/{id}")
  public Views.Quote quote(@PathParam("id") long id) {
    return QuoteViews.quote(quotes.get(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("quotes/{id}/send")
  public Views.Quote sendQuote(@PathParam("id") long id) {
    return QuoteViews.quote(quotes.send(subject(), id));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("quotes/{id}/cancel")
  public Views.Quote cancelQuote(@PathParam("id") long id) {
    return QuoteViews.quote(quotes.cancel(subject(), id));
  }
}
