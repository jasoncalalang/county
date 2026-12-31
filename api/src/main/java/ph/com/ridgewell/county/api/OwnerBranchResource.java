package ph.com.ridgewell.county.api;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/** The branches of the business (ADR 0024). */
@Path("/")
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerBranchResource {
  @GET
  @Path("branches")
  public List<BranchViews.Branch> branches() {
    throw new UnsupportedOperationException();
  }
}
