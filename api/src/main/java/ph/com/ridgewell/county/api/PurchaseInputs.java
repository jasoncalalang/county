package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.SellingUnitRules;

/** What the owner sends of the suppliers and of what is ordered of them (plan PI14). */
public final class PurchaseInputs {
  private PurchaseInputs() {}

  private static final String CONTAINS =
      "Use a whole number from 1 to " + SellingUnitRules.MAX_CONTAINS;
  private static final String RECEIVED =
      "Use at most 9999999.999, with up to 3 decimal places";
  private static final String REVISION = "Use the revision that was read";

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

  /**
   * A new purchase order. Its number, status, totals and what its lines are called come from the
   * server. {@code PurchaseRules} has the bounds of the date.
   */
  public record PurchaseOrder(
      @Schema(nullable = true, description = BranchInputs.OR_THE_FIRST)
          @JsonDeserialize(using = BranchInputs.Id.class)
          @Positive
          Long branchId,
      @NotNull @Positive Long supplierId,
      @Schema(
              implementation = String.class,
              format = "date",
              nullable = true,
              description = "The day the goods are expected, null for none")
          @JsonDeserialize(using = DayDeserializer.class)
          LocalDate expectedOn,
      @Schema(description = "Shown to the supplier") @Size(max = 200) @Storable String note,
      @NotEmpty @Size(max = 50) List<@NotNull @Valid PurchaseLine> lines,
      @NotNull UUID idempotencyKey) {
    Purchases.Draft toRequest() {
      return draft(supplierId, expectedOn, note, lines);
    }
  }

  /**
   * What is bought of one variant. {@code contains} is read as any number and checked: read as an
   * integer, 2.5 would be taken as 2. {@code PurchaseRules} has the bounds of the other two.
   */
  public record PurchaseLine(
      @NotNull @Positive Long variantId,
      @Schema(description = "The unit it is bought in") @NotNull @Positive Long unitId,
      @NotNull(message = CONTAINS)
          @Min(value = 1, message = CONTAINS)
          @Max(value = SellingUnitRules.MAX_CONTAINS, message = CONTAINS)
          @Digits(integer = 4, fraction = 0, message = CONTAINS)
          @Schema(
              type = SchemaType.INTEGER,
              format = "int32",
              description = "How much of the product's own unit one of that unit contains")
          BigDecimal contains,
      @NotNull BigDecimal quantity,
      @Schema(description = "Of one of the unit it is bought in; 0 for goods given free") @NotNull
          BigDecimal cost) {
    Purchases.Line toRequest() {
      return new Purchases.Line(variantId, unitId, contains.intValueExact(), quantity, cost);
    }
  }

  /**
   * The draft that is ordered, as the owner's screen showed it. Its revision is read as {@code
   * contains} is: 1.9 would be taken as 1, and order that.
   */
  public record PurchaseOrderRevision(
      @NotNull(message = REVISION)
          @Min(value = 1, message = REVISION)
          @Max(value = Integer.MAX_VALUE, message = REVISION)
          @Digits(integer = 10, fraction = 0, message = REVISION)
          @Schema(type = SchemaType.INTEGER, format = "int32")
          BigDecimal revision) {
    int shown() {
      return revision.intValueExact();
    }
  }

  /** The whole of a draft: a date or a note left out is none, and the lines are all of them. */
  public record PurchaseOrderEdit(
      @NotNull @Positive Long supplierId,
      @Schema(
              implementation = String.class,
              format = "date",
              nullable = true,
              description = "The day the goods are expected, null for none")
          @JsonDeserialize(using = DayDeserializer.class)
          LocalDate expectedOn,
      @Schema(description = "Shown to the supplier") @Size(max = 200) @Storable String note,
      @NotEmpty @Size(max = 50) List<@NotNull @Valid PurchaseLine> lines) {
    Purchases.Draft toRequest() {
      return draft(supplierId, expectedOn, note, lines);
    }
  }

  private static Purchases.Draft draft(
      long supplierId, LocalDate expectedOn, String note, List<PurchaseLine> lines) {
    return new Purchases.Draft(
        supplierId, expectedOn, note, lines.stream().map(PurchaseLine::toRequest).toList());
  }

  /** Goods that came for a purchase order, by a key that makes a second press of Save harmless. */
  public record PurchaseReceipt(
      @Schema(description = "The number of the supplier's delivery receipt")
          @Size(max = 40)
          @Storable
          String reference,
      @NotEmpty @Size(max = 100) List<@NotNull @Valid PurchaseReceiptLine> lines,
      @NotNull UUID idempotencyKey) {
    Purchases.Arrival toRequest() {
      return new Purchases.Arrival(
          reference, lines.stream().map(PurchaseReceiptLine::toRequest).toList(), idempotencyKey);
    }
  }

  /**
   * What came of one line into one lot, in the product's own unit, whose bounds {@code StockRules}
   * has; {@code LotRules} says what names a lot.
   */
  public record PurchaseReceiptLine(
      @NotNull @Positive Long lineId,
      @NotNull @Digits(integer = 7, fraction = 3, message = RECEIVED) BigDecimal baseQuantity,
      @Schema(description = "What was shown as received of this line before")
          @NotNull
          @DecimalMin("0")
          @Digits(integer = 7, fraction = 3)
          BigDecimal expectedReceived,
      @Schema(nullable = true, description = "With lots, this or the date; without, neither")
          @Size(max = LotRules.MAX_CODE)
          @Storable
          String lotCode,
      @Schema(
              implementation = String.class,
              format = "date",
              nullable = true,
              description = "The last day it is good, null for none")
          @JsonDeserialize(using = DayDeserializer.class)
          LocalDate expiresOn) {
    Purchases.ArrivedLine toRequest() {
      return new Purchases.ArrivedLine(
          lineId, baseQuantity, expectedReceived, LotRules.Identity.typed(lotCode, expiresOn));
    }
  }
}
