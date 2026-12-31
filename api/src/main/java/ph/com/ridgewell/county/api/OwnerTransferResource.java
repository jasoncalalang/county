package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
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

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("stock/transfers")
  @Operation(description = "Takes goods from one open branch and adds them to another, in one step")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = BranchViews.Transfer.class)))
  @APIResponse(
      responseCode = "409",
      description = "A branch is closed, or stock is not tracked for a product")
  public Response make(@NotNull @Valid BranchInputs.Transfer input) {
    return Response.status(201)
        .entity(BranchViews.transfer(transfers.make(subject(), input.toRequest())))
        .build();
  }
}
