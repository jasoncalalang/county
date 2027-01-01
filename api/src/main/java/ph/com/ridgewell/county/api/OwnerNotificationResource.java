package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.NotificationLists;

/** What a member is told of (ADR 0028). Tenant and member come from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerNotificationResource {
  @Inject SecurityIdentity identity;
  @Inject NotificationLists lists;
  @Context UriInfo uri;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("notifications")
  @Operation(description = "What resellers and payers did in the last 30 days, newest first")
  public Views.Page<NotificationViews.Notification> page(
      @Parameter(
              description = "Rows in the page, 1 to 200",
              schema =
                  @Schema(
                      type = SchemaType.INTEGER,
                      minimum = "1",
                      maximum = "200",
                      defaultValue = "50"))
          @QueryParam("limit")
          String limit,
      @Parameter(description = "The nextCursor of the previous page") @QueryParam("after")
          String after) {
    return Cursors.NOTIFICATIONS.view(
        lists.page(subject(), PageParams.position(uri, Cursors.NOTIFICATIONS)),
        NotificationViews::notification);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("notifications/count")
  @Operation(description = "How much of the last 30 days the caller has not marked as read")
  public NotificationViews.Count count() {
    return NotificationViews.count(lists.unread(subject()));
  }
}
