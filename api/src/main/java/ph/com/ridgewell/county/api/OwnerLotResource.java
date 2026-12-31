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
import ph.com.ridgewell.county.persistence.LotLists;
import ph.com.ridgewell.county.persistence.LotTracking;
import ph.com.ridgewell.county.persistence.Lots;

/** The lots of the business's stock (ADR 0025). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerLotResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject LotLists lists;
  @Inject Lots lots;
  @Inject LotTracking tracking;
  @Context UriInfo uri;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/lot-tracking/start")
  @APIResponse(
      responseCode = "200",
      content = @Content(schema = @Schema(implementation = Views.ProductStock.class)))
  @APIResponse(responseCode = "409", description = "Its stock is not tracked, or its lots already are")
  public Views.ProductStock start(@PathParam("id") long id) {
    return StockViews.product(tracking.start(subject(), id));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("products/{id}/lot-tracking/stop")
  @APIResponse(
      responseCode = "200",
      content = @Content(schema = @Schema(implementation = Views.ProductStock.class)))
  @APIResponse(responseCode = "409", description = "Its lots are not tracked")
  public Views.ProductStock stop(@PathParam("id") long id) {
    return StockViews.product(tracking.stop(subject(), id));
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("stock/{variantId}/lots")
  public Views.Lots lots(
      @PathParam("variantId") long variantId,
      @Parameter(
              description = BranchInputs.OF_THE_OPEN,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    return LotViews.lots(lists.ofVariant(subject(), variantId, PageParams.branch(uri)));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("stock/{variantId}/lots")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = Views.LotChange.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.LotChange.class)))
  @APIResponse(responseCode = "409", description =
          "Its stock or its lots are not tracked, 50 lots hold stock and this would fill another,"
              + " or the key was used for another request")
  public Response receive(
      @PathParam("variantId") long variantId, @NotNull @Valid Inputs.LotReceipt input) {
    return moved(
        lots.receive(
            subject(), variantId, BranchInputs.named(input.branchId()), input.toRequest()));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("stock/{variantId}/sorts")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = Views.LotChange.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.LotChange.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "Its stock or its lots are not tracked, 50 lots hold stock and this would fill another,"
              + " or the key was used for another request")
  public Response sort(
      @PathParam("variantId") long variantId, @NotNull @Valid Inputs.LotSort input) {
    return moved(
        lots.sort(
            subject(), variantId, BranchInputs.named(input.branchId()), input.toRequest()));
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("lots/{lotId}")
  public Views.LotDetail lot(@PathParam("lotId") long lotId) {
    return LotViews.detail(lists.lot(subject(), lotId));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("lots/{lotId}")
  @APIResponse(
      responseCode = "200",
      content = @Content(schema = @Schema(implementation = Views.Lot.class)))
  @APIResponse(responseCode = "409", description = "Another lot of the variant has this code and date")
  public Views.Lot correct(
      @PathParam("lotId") long lotId, @NotNull @Valid Inputs.LotCorrection input) {
    return LotViews.lot(lots.correct(subject(), lotId, input.toRequest()));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("lots/{lotId}/removals")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = Views.LotChange.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.LotChange.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "Its stock or its lots are not tracked, or the key was used for another request")
  public Response remove(
      @PathParam("lotId") long lotId, @NotNull @Valid Inputs.LotRemoval input) {
    return moved(lots.remove(subject(), lotId, input.toRequest()));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("lots/{lotId}/counts")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = Views.LotChange.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.LotChange.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "The lot does not hold what was shown, its stock or its lots are not tracked, 50 lots"
              + " hold stock and this would fill another, or the key was used for another request")
  public Response count(@PathParam("lotId") long lotId, @NotNull @Valid Inputs.LotCount input) {
    return moved(lots.count(subject(), lotId, input.toRequest()));
  }

  private static Response moved(Lots.Outcome outcome) {
    return Response.status(outcome.replay() ? 200 : 201)
        .entity(LotViews.change(outcome.change()))
        .build();
  }
}
