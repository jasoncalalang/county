package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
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
  @Context UriInfo uri;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("settings")
  public Views.Business settings(
      @Parameter(
              description = BranchInputs.OF_THE_FIRST,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    return BusinessViews.business(owners.settings(subject(), PageParams.branch(uri)));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("settings")
  public Views.Business settings(
      @Parameter(
              description = BranchInputs.OF_THE_FIRST,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId,
      @jakarta.validation.constraints.NotNull @Valid Inputs.Business input) {
    return BusinessViews.business(
        businessSettings.save(subject(), PageParams.branch(uri), input.toSettings()));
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
      @QueryParam("cutoff") String cutoff, @QueryParam("deliveryDays") List<String> deliveryDays,
      @Parameter(
              description = BranchInputs.OF_THE_FIRST,
              schema = @Schema(type = SchemaType.INTEGER, format = "int64", minimum = "1"))
          @QueryParam("branchId")
          String branchId) {
    return BusinessViews.preview(
        settingsPreviews.preview(subject(), PageParams.branch(uri), cutoff, deliveryDays));
  }
}
