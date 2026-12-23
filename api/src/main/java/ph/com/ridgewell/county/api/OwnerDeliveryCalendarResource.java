package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.DeliveryCalendars;

/**
 * The owner's delivery calendar (plan PI7): cut-offs by weekday and days without delivery. Owner
 * only, reading included (decision 6). The tenant comes from the verified subject.
 */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerDeliveryCalendarResource {
  @Inject SecurityIdentity identity;
  @Inject DeliveryCalendars calendars;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("settings/delivery-calendar")
  public Views.DeliveryCalendar calendar() {
    return DeliveryCalendarViews.calendar(calendars.view(subject()));
  }

  /** Replaces the cut-offs of every weekday; an empty list clears them. */
  @Requires(Access.OWNER)
  @PUT
  @Path("settings/delivery-calendar/cutoffs")
  public Views.DeliveryCalendar cutoffs(@NotNull @Valid Inputs.DayCutoffs input) {
    return DeliveryCalendarViews.calendar(calendars.saveCutoffs(subject(), input.toRequest()));
  }
}
