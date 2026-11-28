package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import ph.com.ridgewell.county.persistence.*;

@Path("/")
@Authenticated
@Produces("application/json")
public class OwnerResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject Owners owners;
  @Inject SettingsPreviews settingsPreviews;

  private String subject() {
    return Subjects.of(identity);
  }

  @GET
  @Path("me")
  public Views.Me me() {
    String subject = subject();
    var jwt = (JsonWebToken) identity.getPrincipal();
    return BusinessViews.me(owners.me(subject, jwt.getClaim("name"), jwt.getClaim("email")));
  }

  @POST
  @Path("tenants")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.Business.class)))
  public Response create(@jakarta.validation.constraints.NotNull @Valid Inputs.Business input) {
    return Response.status(201)
        .entity(BusinessViews.business(owners.create(subject(), input.toSettings())))
        .build();
  }

  @GET
  @Path("settings")
  public Views.Business settings() {
    return BusinessViews.business(owners.settings(subject()));
  }

  @PUT
  @Path("settings")
  public Views.Business settings(
      @jakarta.validation.constraints.NotNull @Valid Inputs.Business input) {
    return BusinessViews.business(owners.saveSettings(subject(), input.toSettings()));
  }

  /**
   * The delivery date an order placed now would get with these settings, for the settings and
   * set-up forms. Takes unsaved values, so it needs a signed-in owner but no business.
   */
  @GET
  @Path("settings/preview")
  public Views.SettingsPreview preview(
      @QueryParam("cutoff") String cutoff, @QueryParam("deliveryDays") List<String> deliveryDays) {
    subject();
    return BusinessViews.preview(settingsPreviews.preview(cutoff, deliveryDays));
  }
}
