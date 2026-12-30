package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.persistence.PurchaseLists;
import ph.com.ridgewell.county.persistence.Suppliers;

/**
 * Who the business buys from (plan PI14). Their contact details are personal data, so only the
 * owner sees them, and they are found by id alone: no address of the API carries one.
 */
@Path("/")
@Authenticated
@Produces("application/json")
@Tag(name = "Owner Resource")
public class OwnerSupplierResource {
  @Inject io.quarkus.security.identity.SecurityIdentity identity;
  @Inject PurchaseLists lists;
  @Inject Suppliers suppliers;

  private String subject() {
    return Subjects.of(identity);
  }

  @Requires(Access.OWNER)
  @GET
  @Path("suppliers")
  public List<PurchaseViews.Supplier> suppliers() {
    return lists.suppliers(subject()).stream().map(PurchaseViews::supplier).toList();
  }

  @Requires(Access.OWNER)
  @POST
  @Path("suppliers")
  @APIResponse(
      responseCode = "201",
      content = @Content(schema = @Schema(implementation = PurchaseViews.Supplier.class)))
  public Response supplier(@NotNull @Valid PurchaseInputs.Supplier input) {
    return Response.status(201)
        .entity(PurchaseViews.supplier(suppliers.create(subject(), input.toRequest())))
        .build();
  }

  @Requires(Access.OWNER)
  @PUT
  @Path("suppliers/{id}")
  @Operation(description = "The whole supplier: a field left out is none, but for active")
  public PurchaseViews.Supplier supplier(
      @PathParam("id") long id, @NotNull @Valid PurchaseInputs.SupplierEdit input) {
    return PurchaseViews.supplier(
        suppliers.update(subject(), id, input.toRequest(), input.active()));
  }

  @Requires(Access.OWNER)
  @GET
  @Path("suppliers/{id}/last-lines")
  @Operation(description = "How each variant was last bought of the supplier, at most 200")
  public List<PurchaseViews.LastLine> lastLines(@PathParam("id") long id) {
    return lists.lastLines(subject(), id).stream().map(PurchaseViews::lastLine).toList();
  }
}
