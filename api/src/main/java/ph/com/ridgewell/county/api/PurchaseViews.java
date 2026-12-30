package ph.com.ridgewell.county.api;

import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.Purchases;

/** The wire form of the suppliers and of what is ordered of them (plan PI14). */
public final class PurchaseViews {
  private PurchaseViews() {}

  @Schema(name = "SupplierView", description = "Who the business buys from; only the owner sees it")
  public record Supplier(
      long id,
      String name,
      @Schema(description = "Who to ask for, empty for none") String contactName,
      @Schema(nullable = true) String mobile,
      @Schema(nullable = true) String email,
      String address,
      String note,
      @Schema(description = "A retired supplier takes no new purchase order") boolean active) {}

  static Supplier supplier(Purchases.Supplier s) {
    return new Supplier(
        s.id(),
        s.name(),
        s.contactName(),
        s.mobile(),
        s.email(),
        s.address(),
        s.note(),
        s.active());
  }
}
