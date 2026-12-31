package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.DeliveryCalendars;

/**
 * The owner's delivery calendar (plan PI7): cut-offs by weekday, days without delivery and a
 * reseller's delivery days. Owner only, reading included (decision 6). The tenant comes from the
 * verified subject.
 */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerDeliveryCalendarResource {
  @Inject SecurityIdentity identity;
  @Inject DeliveryCalendars calendars;
  @Context UriInfo uri;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("settings/delivery-calendar")
  public Views.DeliveryCalendar calendar(
      @Parameter(
              description = BranchInputs.OF_THE_FIRST,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    return DeliveryCalendarViews.calendar(calendars.view(subject(), PageParams.branch(uri)));
  }

  /** Replaces the cut-offs of every weekday; an empty list clears them. */
  @Requires(Access.OWNER)
  @PUT
  @Path("settings/delivery-calendar/cutoffs")
  public Views.DeliveryCalendar cutoffs(
      @Parameter(
              description = BranchInputs.OF_THE_FIRST,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId,
      @NotNull @Valid Inputs.DayCutoffs input) {
    return DeliveryCalendarViews.calendar(
        calendars.saveCutoffs(subject(), PageParams.branch(uri), input.toRequest()));
  }

  /**
   * Makes the date a day without delivery, or renames the day it already is. The date is text so
   * that one that is not a date is a field error on {@code date}, not a missing path.
   */
  @Requires(Access.OWNER)
  @PUT
  @Path("settings/delivery-calendar/blackouts/{date}")
  public Views.DeliveryCalendar closeDay(
      @PathParam("date") String date,
      @Parameter(
              description = BranchInputs.OF_THE_FIRST,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId,
      @RequestBody(required = false) @Valid Inputs.Blackout input) {
    return DeliveryCalendarViews.calendar(
        calendars.setBlackout(
            subject(), PageParams.branch(uri), date, Inputs.Blackout.labelOf(input)));
  }

  @Requires(Access.OWNER)
  @DELETE
  @Path("settings/delivery-calendar/blackouts/{date}")
  @APIResponse(responseCode = "204", description = "A delivery day again")
  public Response openDay(
      @PathParam("date") String date,
      @Parameter(
              description = BranchInputs.OF_THE_FIRST,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    calendars.removeBlackout(subject(), PageParams.branch(uri), date);
    return Response.noContent().build();
  }

  /** Limits a reseller to some of the business's delivery days; an empty list clears them. */
  @Requires(Access.OWNER)
  @PUT
  @Path("resellers/{id}/delivery-days")
  public Views.Reseller resellerDays(
      @PathParam("id") long id, @NotNull @Valid Inputs.ResellerDays input) {
    return ResellerViews.reseller(
        calendars.saveResellerDays(subject(), id, input.deliveryDays()));
  }
}
