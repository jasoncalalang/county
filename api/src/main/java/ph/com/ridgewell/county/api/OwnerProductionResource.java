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
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Production;
import ph.com.ridgewell.county.persistence.ProductionDay;

/** What the business has to make and what it made (plan PI13). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerProductionResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Production production;
  @Inject ProductionDay day;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("production-run")
  public Views.ProductionRun production(@QueryParam("date") String date) {
    return ProductionViews.run(day.of(subject(), date));
  }

  @Requires(Access.MEMBER)
  @POST
  @Path("production-runs")
  @APIResponse(
      responseCode = "200",
      description = "Idempotent replay",
      content = @Content(schema = @Schema(implementation = Views.ProductionRecord.class)))
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.ProductionRecord.class)))
  @APIResponse(responseCode = "409", description = "The key was used for another run")
  public Response record(@NotNull @Valid Inputs.ProductionRecord input) {
    var outcome = production.record(subject(), input.toRequest());
    return Response.status(outcome.replay() ? 200 : 201)
        .entity(ProductionViews.record(outcome.run()))
        .build();
  }
}
