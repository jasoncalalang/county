package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Imports;

/**
 * The owner's file imports, as typed rows: the browser reads the file. Only the owner imports, and
 * the tenant comes from the verified subject.
 */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerImportResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Imports imports;

  @Requires(Access.OWNER)
  @POST
  @Path("imports/products")
  @APIResponse(
      responseCode = "201",
      description = "Every row was created",
      content = @Content(schema = @Schema(implementation = Views.ImportSummary.class)))
  @APIResponse(
      responseCode = "200",
      description = "The key was already used: the first answer, and nothing created",
      content = @Content(schema = @Schema(implementation = Views.ImportSummary.class)))
  public Response products(@NotNull @Valid Inputs.ProductImport input) {
    return answer(
        imports.products(Subjects.of(identity), input.toRequests(), input.idempotencyKey()));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("imports/resellers")
  @APIResponse(
      responseCode = "201",
      description = "Every row was created",
      content = @Content(schema = @Schema(implementation = Views.ImportSummary.class)))
  @APIResponse(
      responseCode = "200",
      description = "The key was already used: the first answer, and nothing created",
      content = @Content(schema = @Schema(implementation = Views.ImportSummary.class)))
  public Response resellers(@NotNull @Valid Inputs.ResellerImport input) {
    return answer(
        imports.resellers(
            Subjects.of(identity),
            BranchInputs.named(input.branchId()),
            input.toRequests(),
            input.idempotencyKey()));
  }

  private static Response answer(Imports.Import outcome) {
    return Response.status(outcome.replay() ? 200 : 201)
        .entity(new Views.ImportSummary(outcome.summary().created()))
        .build();
  }
}
