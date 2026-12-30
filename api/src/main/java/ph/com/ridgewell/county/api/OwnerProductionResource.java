package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.ProductionRuns;

/** What the business has to make (plan PI13). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerProductionResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject ProductionRuns productionRuns;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("production-run")
  public Views.ProductionRun production(@QueryParam("date") String date) {
    return ProductionViews.run(productionRuns.of(subject(), date));
  }
}
