package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.BranchLists;

/** The branches of the business (ADR 0024): every member reads them, the owner changes them. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerBranchResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject BranchLists lists;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("branches")
  public List<BranchViews.Branch> branches() {
    return lists.all(subject()).stream().map(BranchViews::branch).toList();
  }
}
