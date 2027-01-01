package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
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
import ph.com.ridgewell.county.persistence.PaymentCredit;
import ph.com.ridgewell.county.persistence.PaymentLists;
import ph.com.ridgewell.county.persistence.Payments;
import ph.com.ridgewell.county.persistence.Receivables;

/** What resellers paid (ADR 0026). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerPaymentResource {
  @Inject SecurityIdentity identity;
  @Inject PaymentCredit credit;
  @Inject PaymentLists lists;
  @Inject Payments payments;
  @Inject Receivables receivables;
  @Context UriInfo uri;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("resellers/{id}/payments")
  @Operation(description = "Records money that came from a reseller, and what of it is for which order")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = PaymentViews.Payment.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = PaymentViews.Payment.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "The key was used for another payment, or an order it is for is cancelled or owes less"
              + " than it brings")
  public Response record(
      @PathParam("id") long id, @NotNull @Valid PaymentInputs.Payment input) {
    var outcome = payments.record(subject(), id, input.toDraft());
    return Response.status(outcome.replay() ? 200 : 201)
        .entity(PaymentViews.payment(outcome.payment()))
        .build();
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("resellers/{id}/payments")
  @Operation(description = "What a reseller paid, newest first, voided payments too")
  public Views.Page<PaymentViews.Payment> page(
      @PathParam("id") long id,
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
          String after) {
    return Cursors.PAYMENTS.view(
        lists.page(subject(), id, PageParams.position(uri, Cursors.PAYMENTS)),
        PaymentViews::payment);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("resellers/{id}/receivable")
  @Operation(description = "What a reseller owes and has left over, and for which orders")
  public PaymentViews.Receivable receivable(@PathParam("id") long id) {
    return PaymentViews.receivable(receivables.receivable(subject(), id));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("payments/{id}/void")
  @Operation(
      description =
          "Voids a payment recorded by mistake; one that is voided already keeps its first reason")
  public PaymentViews.Payment voided(
      @PathParam("id") long id, @NotNull @Valid PaymentInputs.Void input) {
    return PaymentViews.payment(payments.voided(subject(), id, input.toReason()));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("orders/{id}/credit")
  @Operation(
      description =
          "Puts the credit of its reseller on an order: as much as it owes, or all there is")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = BranchViews.OwnerOrder.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = BranchViews.OwnerOrder.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "The key was used for another order, the order is cancelled, marked paid or owes"
              + " nothing, or its reseller has no credit")
  public Response useCredit(
      @PathParam("id") long id, @NotNull @Valid PaymentInputs.UseOfCredit input) {
    var outcome = credit.use(subject(), id, input.idempotencyKey());
    return Response.status(outcome.replay() ? 200 : 201)
        .entity(OrderViews.ownerOrder(outcome.order()))
        .build();
  }
}
