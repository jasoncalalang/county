package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.Units;

/** The business's own units. Only the owner sees the list; tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerUnitResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Units units;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("units")
  public List<Views.Unit> units() {
    return units.list(subject()).stream().map(UnitViews::unit).toList();
  }
}
