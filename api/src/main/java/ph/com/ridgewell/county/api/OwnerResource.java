package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.*;

@Path("/")
@Authenticated
@Produces("application/json")
public class OwnerResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Owners owners;
  @Inject BusinessSettings businessSettings;
  @Inject SettingsPreviews settingsPreviews;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("settings")
  public Views.Business settings() {
    return BusinessViews.business(owners.settings(subject(), BranchInputs.named(null)));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("settings")
  public Views.Business settings(
      @jakarta.validation.constraints.NotNull @Valid Inputs.Business input) {
    return BusinessViews.business(businessSettings.save(subject(), input.toSettings()));
  }

  /**
   * The delivery date an order placed now would get with these settings, for the settings and
   * set-up forms. Takes unsaved values, so it needs a signed-in owner but no business; a caller
   * with one gets its delivery calendar applied to them.
   */
  @Requires(Access.SIGNED_IN)
  @GET
  @Path("settings/preview")
  public Views.SettingsPreview preview(
      @QueryParam("cutoff") String cutoff, @QueryParam("deliveryDays") List<String> deliveryDays) {
    return BusinessViews.preview(settingsPreviews.preview(subject(), cutoff, deliveryDays));
  }
}
