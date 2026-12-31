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
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.BranchClosing;
import ph.com.ridgewell.county.persistence.BranchEdits;
import ph.com.ridgewell.county.persistence.BranchLists;
import ph.com.ridgewell.county.persistence.ResellerBranches;

/** The branches of the business (ADR 0024): every member reads them, the owner changes them. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerBranchResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject BranchClosing closing;
  @Inject BranchEdits edits;
  @Inject BranchLists lists;
  @Inject ResellerBranches resellers;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("branches")
  public List<BranchViews.Branch> branches() {
    return lists.all(subject()).stream().map(BranchViews::branch).toList();
  }

  @Requires(Access.OWNER)
  @POST
  @Path("branches")
  @Operation(description = "The branch starts with the calendar of the first one and no stock")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = BranchViews.Branch.class)))
  public Response branch(@NotNull @Valid BranchInputs.NewBranch input) {
    return Response.status(201)
        .entity(BranchViews.branch(edits.create(subject(), input.name())))
        .build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("branches/{id}")
  public BranchViews.Branch branch(
      @PathParam("id") long id, @NotNull @Valid BranchInputs.BranchEdit input) {
    return BranchViews.branch(edits.update(subject(), id, input.toSettings()));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("branches/{id}/close")
  @Operation(
      description =
          "Refused for the first branch and while resellers, open orders, open purchase orders or"
              + " stock are at it")
  public BranchViews.Branch close(@PathParam("id") long id) {
    return BranchViews.branch(closing.close(subject(), id));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("resellers/{id}/branch")
  @Operation(description = "Orders placed before stay at the branch they are at")
  public Views.Reseller resellerBranch(
      @PathParam("id") long id, @NotNull @Valid BranchInputs.ResellerBranch input) {
    return ResellerViews.reseller(resellers.move(subject(), id, input.branchId()));
  }
}
