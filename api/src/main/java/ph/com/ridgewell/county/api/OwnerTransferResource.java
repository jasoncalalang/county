package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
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
import ph.com.ridgewell.county.persistence.TransferLists;
import ph.com.ridgewell.county.persistence.Transfers;

/**
 * Goods that go from one branch to another (ADR 0024, Decision 6). Tenant comes from the verified
 * subject.
 */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerTransferResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Transfers transfers;
  @Inject TransferLists lists;
  @Context UriInfo uri;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("stock/transfers")
  @Operation(description = "What went from one branch to another, newest first")
  public Views.Page<BranchViews.Transfer> page(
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
    return Cursors.TRANSFERS.view(
        lists.page(subject(), PageParams.position(uri, Cursors.TRANSFERS)), BranchViews::transfer);
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("stock/transfers")
  @Operation(description = "Takes goods from one open branch and adds them to another, in one step")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = BranchViews.Transfer.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = BranchViews.Transfer.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "The key was used for another transfer, a branch is closed, stock or lots are not tracked"
              + " for a product, or the branch has as many lots of it with stock as may be")
  public Response make(@NotNull @Valid BranchInputs.Transfer input) {
    var outcome = transfers.make(subject(), input.toRequest());
    return Response.status(outcome.replay() ? 200 : 201)
        .entity(BranchViews.transfer(outcome.transfer()))
        .build();
  }
}
