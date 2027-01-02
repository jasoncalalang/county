package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.ResellerTexts;
import ph.com.ridgewell.county.persistence.SmsConnections;
import ph.com.ridgewell.county.persistence.SmsLists;

/** The business's texts to its resellers (ADR 0028). The tenant comes from the verified subject. */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerSmsResource {
  @Inject SecurityIdentity identity;
  @Inject SmsLists lists;
  @Inject ResellerTexts resellers;
  @Inject SmsConnections connections;
  @Context UriInfo uri;

  @Requires(Access.OWNER)
  @GET
  @Path("settings/sms")
  public SmsViews.Connection status() {
    return SmsViews.connection(connections.status(Subjects.of(identity)));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("settings/sms")
  @Operation(
      description =
          "Connects the business's Semaphore account, in the place of the one before. Semaphore is"
              + " asked whether it knows the key")
  @APIResponse(
      responseCode = "200",
      content = @Content(schema = @Schema(implementation = SmsViews.Connection.class)))
  @APIResponse(
      responseCode = "503",
      description = "Semaphore did not answer, or this deployment cannot keep a key")
  public SmsViews.Connection connect(@NotNull @Valid SmsInputs.SemaphoreAccount input) {
    return SmsViews.connection(
        connections.connect(Subjects.of(identity), input.apiKey(), input.senderName()));
  }

  @Requires(Access.OWNER)
  @DELETE
  @Path("settings/sms")
  public SmsViews.Connection disconnect() {
    return SmsViews.connection(connections.disconnect(Subjects.of(identity)));
  }

  @Requires(Access.OWNER)
  @GET
  @Path("sms-messages")
  @Operation(description = "The texts to resellers and what became of each, newest first")
  public Views.Page<SmsViews.Message> page(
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
    return Cursors.SMS.view(
        lists.page(Subjects.of(identity), PageParams.position(uri, Cursors.SMS)),
        SmsViews::message);
  }

  @Requires(Access.OWNER)
  @POST
  @Path("resellers/{id}/sms/start")
  public Views.Reseller start(@PathParam("id") long id) {
    return ResellerViews.reseller(resellers.start(Subjects.of(identity), id));
  }

  /** Any member's: whoever hears that a reseller wants no texts can stop them. */
  @Requires(Access.MEMBER)
  @POST
  @Path("resellers/{id}/sms/stop")
  public Views.Reseller stop(@PathParam("id") long id) {
    return ResellerViews.reseller(resellers.stop(Subjects.of(identity), id));
  }
}
