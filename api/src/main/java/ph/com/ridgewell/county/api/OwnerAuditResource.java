package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import java.util.Optional;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Wire;
import ph.com.ridgewell.county.persistence.AuditLists;

/** The owner's audit log: read only, and only by the owner. Tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerAuditResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @jakarta.ws.rs.core.Context jakarta.ws.rs.core.UriInfo uri;
  @Inject AuditLists lists;

  @Requires(Access.OWNER)
  @GET
  @Path("audit-log")
  public Views.Page<Views.AuditEntry> auditLog(
      @Parameter(
              description = "Entries in the page, 1 to 200",
              schema =
                  @Schema(
                      type = SchemaType.INTEGER,
                      minimum = "1",
                      maximum = "200",
                      defaultValue = "50"))
          @QueryParam("limit")
          String limit,
      @Parameter(description = "The nextCursor of the previous page") @QueryParam("after")
          String after,
      @Parameter(
              description = "Only the changes of this area; absent lists them all",
              schema =
                  @Schema(
                      type = SchemaType.STRING,
                      enumeration = {
                        "catalog", "resellers", "settings", "staff", "quotes", "purchasing"
                      }))
          @QueryParam("area")
          String area) {
    // An empty `area=` arrives as null: read it as the empty text so that it is refused.
    if (area == null && uri.getQueryParameters().containsKey("area")) area = "";
    return Cursors.AUDIT.view(
        lists.page(
            Subjects.of(identity),
            area == null ? Optional.empty() : Optional.of(area(area)),
            PageParams.position(uri, Cursors.AUDIT)),
        AuditViews::entry);
  }

  /** Exactly one of the six areas' names, or a 422 on `area` that does not repeat the text. */
  private static Audit.Area area(String text) {
    return Wire.exact(Audit.Area.class, text)
        .orElseThrow(
            () ->
                Problem.field(
                    "area", "Use catalog, resellers, settings, staff, quotes or purchasing"));
  }
}
