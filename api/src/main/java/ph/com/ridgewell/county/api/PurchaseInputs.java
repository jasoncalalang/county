package ph.com.ridgewell.county.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.Purchases;

/** What the owner sends of the suppliers and of what is ordered of them (plan PI14). */
public final class PurchaseInputs {
  private PurchaseInputs() {}

  /** A new supplier. Only its name is needed. */
  public record Supplier(
      @NotBlank @Size(max = 80) @Storable String name,
      @Size(max = 80) @Storable String contactName,
      @Schema(nullable = true, description = "A Philippine mobile number") String mobile,
      @Schema(nullable = true) @InvitationAddress String email,
      @Size(max = 200) @Storable String address,
      @Size(max = 200) @Storable String note) {
    Purchases.SupplierDetails toRequest() {
      return new Purchases.SupplierDetails(name, contactName, mobile, email, address, note);
    }
  }

  /** The whole of a supplier; {@code active} stays as it is when it is left out. */
  public record SupplierEdit(
      @NotBlank @Size(max = 80) @Storable String name,
      @Size(max = 80) @Storable String contactName,
      @Schema(nullable = true, description = "A Philippine mobile number") String mobile,
      @Schema(nullable = true) @InvitationAddress String email,
      @Size(max = 200) @Storable String address,
      @Size(max = 200) @Storable String note,
      Boolean active) {
    Purchases.SupplierDetails toRequest() {
      return new Purchases.SupplierDetails(name, contactName, mobile, email, address, note);
    }
  }
}
