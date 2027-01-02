package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.NotificationLists;
import ph.com.ridgewell.county.persistence.NotificationMarks;
import ph.com.ridgewell.county.persistence.NotificationSettings;

/** What a member is told of (ADR 0028). Tenant and member come from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerNotificationResource {
  @Inject SecurityIdentity identity;
  @Inject NotificationLists lists;
  @Inject NotificationMarks marks;
  @Inject NotificationSettings settings;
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

  @Requires(Access.MEMBER)
  @POST
  @Path("notifications/read")
  @Operation(
      description =
          "The caller has read everything up to an id. It never goes back, and is safe to send again")
  @APIResponse(responseCode = "204", description = "Marked")
  public Response read(@NotNull @Valid NotificationInputs.ReadUpTo input) {
    marks.read(subject(), input.upTo());
    return Response.noContent().build();
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("notifications/settings")
  @Operation(description = "Whether the caller gets what happens by email")
  public NotificationViews.Setting settings() {
    return NotificationViews.setting(settings.of(subject()));
  }

  @Requires(Access.MEMBER)
  @PUT
  @Path("notifications/settings")
  @Operation(
      description =
          "Turns the caller's own email on or off. It goes to the address of their Google account")
  @APIResponse(
      responseCode = "200",
      content = @Content(schema = @Schema(implementation = NotificationViews.Setting.class)))
  @APIResponse(responseCode = "503", description = "Email is not set up on this server")
  public NotificationViews.Setting set(@NotNull @Valid NotificationInputs.EmailWanted input) {
    return NotificationViews.setting(settings.set(subject(), input.email()));
  }
}
