package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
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
import ph.com.ridgewell.county.persistence.Receiving;
import ph.com.ridgewell.county.persistence.ReceivingLists;

/** Goods coming in of what was ordered, which every member receives (plan PI14). */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerReceivingResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Receiving receiving;
  @Inject ReceivingLists lists;
  @Context UriInfo uri;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("receiving")
  @Operation(description = "What is ordered and not closed, by the day it is expected, those with none last")
  public Views.Page<ReceivingViews.Row> toCome(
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
    var position = PageParams.position(uri, Cursors.RECEIVING);
    return Cursors.RECEIVING.view(
        lists.page(subject(), PageParams.branch(uri), position), ReceivingViews::row);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("receiving/{purchaseOrderId}")
  @Operation(description = "An ordered or a closed purchase order; a draft or a cancelled one is a 404")
  public ReceivingViews.Receiving one(@PathParam("purchaseOrderId") long purchaseOrderId) {
    return ReceivingViews.receiving(lists.one(subject(), purchaseOrderId));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("receiving/{purchaseOrderId}/receipts")
  @Operation(description = "Goods that came, which are added to the stock of each product")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = ReceivingViews.Receiving.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = ReceivingViews.Receiving.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "The purchase order is not ordered; goods were received of a line since it was shown; the"
              + " key was used for another receipt; or a line would open a 51st lot with stock"
              + " under its variant (use the code and date of a lot that already holds stock)")
  public Response receive(
      @PathParam("purchaseOrderId") long purchaseOrderId,
      @NotNull @Valid PurchaseInputs.PurchaseReceipt input) {
    var outcome = receiving.receive(subject(), purchaseOrderId, input.toRequest());
    return Response.status(outcome.replay() ? 200 : 201)
        .entity(ReceivingViews.receiving(outcome.order()))
        .build();
  }
}
