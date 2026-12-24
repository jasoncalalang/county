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
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.PriceTiers;
import ph.com.ridgewell.county.persistence.TierPrices;

/**
 * The owner's price tiers, the tier prices of selling units, and a reseller's tier. Tenant comes from
 * the verified subject.
 */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerPriceTierResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject PriceTiers priceTiers;
  @Inject TierPrices tierPrices;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.MEMBER)
  @GET
  @Path("price-tiers")
  public List<Views.PriceTier> priceTiers() {
    return CatalogViews.priceTiers(priceTiers.priceTiers(subject()));
  }

  @Requires(Access.OWNER)
  @POST
  @Path("price-tiers")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = Views.PriceTier.class)))
  public Response priceTier(
      @jakarta.validation.constraints.NotNull @Valid Inputs.PriceTier input) {
    return Response.status(201)
        .entity(
            CatalogViews.priceTier(
                priceTiers.createPriceTier(subject(), input.name(), input.active())))
        .build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("price-tiers/{id}")
  public Views.PriceTier priceTier(
      @PathParam("id") long id,
      @jakarta.validation.constraints.NotNull @Valid Inputs.PriceTier input) {
    return CatalogViews.priceTier(
        priceTiers.updatePriceTier(subject(), id, input.name(), input.active()));
  }

  @Requires(Access.OWNER)
  @GET
  @Path("price-tiers/{id}/prices")
  public Views.TierPrices tierPrices(@PathParam("id") long id) {
    return CatalogViews.tierPrices(tierPrices.list(subject(), id));
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("products/{id}/tier-prices/{tierId}")
  public Views.TierPrices setTierPrice(
      @PathParam("id") long id,
      @PathParam("tierId") long tierId,
      @jakarta.validation.constraints.NotNull @Valid Inputs.TierPrice input) {
    return CatalogViews.tierPrices(tierPrices.setOnProduct(subject(), id, tierId, input.price()));
  }

  @Requires(Access.OWNER)
  @DELETE
  @Path("products/{id}/tier-prices/{tierId}")
  @APIResponse(responseCode = "204", description = "No Content")
  public Response clearTierPrice(@PathParam("id") long id, @PathParam("tierId") long tierId) {
    tierPrices.clearOnProduct(subject(), id, tierId);
    return Response.noContent().build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}")
  public Views.TierPrices setSellingUnitTierPrice(
      @PathParam("id") long id,
      @PathParam("sellingUnitId") long sellingUnitId,
      @PathParam("tierId") long tierId,
      @jakarta.validation.constraints.NotNull @Valid Inputs.TierPrice input) {
    return CatalogViews.tierPrices(
        tierPrices.setOnSellingUnit(subject(), id, sellingUnitId, tierId, input.price()));
  }

  @Requires(Access.OWNER)
  @DELETE
  @Path("products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}")
  @APIResponse(responseCode = "204", description = "No Content")
  public Response clearSellingUnitTierPrice(
      @PathParam("id") long id,
      @PathParam("sellingUnitId") long sellingUnitId,
      @PathParam("tierId") long tierId) {
    tierPrices.clearOnSellingUnit(subject(), id, sellingUnitId, tierId);
    return Response.noContent().build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("resellers/{id}/price-tier")
  public Views.Reseller resellerTier(
      @PathParam("id") long id,
      @jakarta.validation.constraints.NotNull @Valid Inputs.ResellerTier input) {
    Long tier = input.priceTierId();
    return ResellerViews.reseller(
        tier == null
            ? priceTiers.clearResellerTier(subject(), id)
            : priceTiers.assignResellerTier(subject(), id, tier));
  }
}
