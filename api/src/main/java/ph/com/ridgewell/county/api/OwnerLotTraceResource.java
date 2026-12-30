package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.LotLists;

/** What is read across the lots of a business (ADR 0025). Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerLotTraceResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Context UriInfo uri;
  @Inject LotLists lists;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("lots/expiring")
  public Views.ExpiringLots expiring(
      @Parameter(
              description = "How many days ahead to look",
              schema =
                  @Schema(
                      type = SchemaType.INTEGER,
                      enumeration = {"7", "30", "60", "90"},
                      defaultValue = "30"))
          @QueryParam("days")
          String days) {
    return LotViews.expiring(lists.expiring(subject(), PageParams.days(uri)));
  }
}
