package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.InvitationRules;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.RecipeRules;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.SellingUnitRules;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.domain.VariantRules;

public final class Inputs {
  private Inputs() {}

  /** HH:mm, the only form the order window accepts: no seconds, so not {@code format: time}. */
  private static final String HOURS_AND_MINUTES = "^([01]\\d|2[0-3]):[0-5]\\d$";

  public record Business(
      @NotBlank @Size(max = 80) @Storable String name,
      @NotNull String cutoff,
      @NotEmpty Set<@NotNull @Min(1) @Max(7) Integer> deliveryDays) {
    Requests.Settings toSettings() {
      return new Requests.Settings(name, cutoff, deliveryDays);
    }
  }

  public record OrderWindow(
      @Schema(pattern = HOURS_AND_MINUTES, nullable = true) String start,
      @Schema(pattern = HOURS_AND_MINUTES, nullable = true) String end,
      @NotNull
          @Size(max = 6, message = "Leave at least one day open")
          Set<@NotNull @Min(1) @Max(7) Integer> restrictedDays) {
    Requests.OrderWindow toRequest() {
      return new Requests.OrderWindow(start, end, restrictedDays);
    }
  }

  /** The message of a cut-off that is not a time such as {@code 16:00}; it never repeats the text. */
  private static final String TIME = "Enter a time such as 16:00";

  /** Every weekday's own cut-off, replacing those saved; an empty list clears them. */
  public record DayCutoffs(@NotNull @Size(max = 7) List<@NotNull @Valid DayCutoff> cutoffs) {
    List<Requests.DayCutoff> toRequest() {
      return cutoffs.stream().map(c -> new Requests.DayCutoff(c.day(), c.cutoff())).toList();
    }
  }

  /** A weekday, 1 Monday to 7 Sunday, and its cut-off as {@code HH:mm}. */
  public record DayCutoff(
      @NotNull @Min(1) @Max(7) Integer day,
      @NotNull(message = TIME) @Pattern(regexp = HOURS_AND_MINUTES, message = TIME) String cutoff) {}

  /** The days a reseller takes deliveries, from the business's own; empty clears them. */
  public record ResellerDays(@NotNull Set<@NotNull @Min(1) @Max(7) Integer> deliveryDays) {}

  /** A day without delivery's optional note, shown only to the owner. */
  public record Blackout(@Size(max = 80) @Storable String label) {
    /** The note of an optional body: none when no body was sent. */
    static String labelOf(Blackout input) {
      return input == null ? null : input.label();
    }
  }

  /** A new unit. Whether it takes fractions is said once, here. */
  public record Unit(
      @NotBlank @Size(max = 20) @Storable String name, @NotNull Boolean fractional) {
    Requests.Unit toRequest() {
      return new Requests.Unit(name, fractional);
    }
  }

  /** A saved unit. It has no {@code fractional}: a body that carries one changes nothing. */
  public record UnitEdit(@NotBlank @Size(max = 20) @Storable String name, Boolean active) {
    Requests.UnitEdit toRequest() {
      return new Requests.UnitEdit(name, active);
    }
  }

  /** A product, on one of the business's units. */
  public record Product(
      @NotBlank @Size(max = 80) @Storable String name,
      @NotNull(message = "Choose a unit") @Positive Long unitId,
      @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2)
          BigDecimal price,
      Boolean active,
      @DecimalMin(value = "0", message = "Use 0 or more")
          @DecimalMax(value = "9999", message = "Use at most 9999")
          @Digits(
              integer = 4,
              fraction = 3,
              message = "Use up to 3 decimal places and no more than 9999")
          BigDecimal minOrderQuantity) {
    Requests.Product toRequest() {
      return new Requests.Product(name, unitId, price, active, minOrderQuantity);
    }
  }

  /**
   * A product that is not for sale, such as what goes into a recipe. A price or a minimum is
   * refused rather than ignored: whoever sends one means a product to sell.
   */
  public record NotForSale(
      @NotBlank @Size(max = 80) @Storable String name,
      @NotNull(message = "Choose a unit") @Positive Long unitId,
      @Null(message = "A product that is not for sale has no price") @Schema(hidden = true)
          BigDecimal price,
      @Null(message = "A product that is not for sale has no minimum order") @Schema(hidden = true)
          BigDecimal minOrderQuantity) {
    Requests.NotForSale toRequest() {
      return new Requests.NotForSale(name, unitId);
    }
  }

  /**
   * A saved product. It has no price: a product is priced on its selling units, and a price sent
   * here is refused rather than ignored.
   */
  public record ProductEdit(
      @NotBlank @Size(max = 80) @Storable String name,
      @NotNull(message = "Choose a unit") @Positive Long unitId,
      @Null(message = "Change a price on its selling unit") @Schema(hidden = true) BigDecimal price,
      Boolean active,
      @DecimalMin(value = "0", message = "Use 0 or more")
          @DecimalMax(value = "9999", message = "Use at most 9999")
          @Digits(
              integer = 4,
              fraction = 3,
              message = "Use up to 3 decimal places and no more than 9999")
          BigDecimal minOrderQuantity) {
    Requests.ProductEdit toRequest() {
      return new Requests.ProductEdit(name, unitId, active, minOrderQuantity);
    }
  }

  /** One more variant of a product, which starts with the product's base unit at this price. */
  public record NewVariant(
      @NotBlank @Size(max = VariantRules.MAX_LABEL) @Storable String label,
      @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2)
          BigDecimal price) {
    Requests.NewVariant toRequest() {
      return new Requests.NewVariant(label, price);
    }
  }

  /** A saved variant. Its label may be empty while it is the product's only one. */
  public record Variant(
      @NotNull @Size(max = VariantRules.MAX_LABEL) @Storable String label,
      @NotNull Boolean active) {
    Requests.Variant toRequest() {
      return new Requests.Variant(label, active);
    }
  }

  /** The message of a bigger unit that does not contain a whole number of the base unit. */
  private static final String CONTAINS = "Use a whole number from 2 to 1000";

  /**
   * A bigger unit to sell a product by. {@code contains} is read as any number and checked: read as
   * an integer, 2.5 would be taken as 2.
   */
  public record SellingUnit(
      @NotNull @Positive Long variantId,
      @NotNull @Positive Long unitId,
      @NotNull(message = CONTAINS)
          @Min(value = SellingUnitRules.MIN_CONTAINS, message = CONTAINS)
          @Max(value = SellingUnitRules.MAX_CONTAINS, message = CONTAINS)
          @Digits(integer = 4, fraction = 0, message = CONTAINS)
          @Schema(type = SchemaType.INTEGER, format = "int32")
          BigDecimal contains,
      @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2)
          BigDecimal price) {
    Requests.SellingUnit toRequest() {
      return new Requests.SellingUnit(variantId, unitId, contains.intValueExact(), price);
    }
  }

  /** A saved selling unit. A body that carries a unit or what it contains changes neither. */
  public record SellingUnitEdit(
      @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2)
          BigDecimal price,
      Boolean active) {
    Requests.SellingUnitEdit toRequest() {
      return new Requests.SellingUnitEdit(price, active);
    }
  }

  /** The count a product's stock starts from: one row for each of its variants. */
  public record StockStart(
      @NotNull(message = StockRules.EVERY_VARIANT)
          @Size(min = 1, max = VariantRules.MAX_PER_PRODUCT, message = StockRules.EVERY_VARIANT)
          List<@NotNull @Valid OpeningCount> counts) {
    List<Requests.OpeningCount> toRequests() {
      return counts.stream().map(OpeningCount::toRequest).toList();
    }
  }

  /**
   * What was counted of a variant at a branch, and what was shown as promised of it. The bounds of
   * a count depend on the product's unit: {@code StockRules} has them.
   */
  public record OpeningCount(
      @NotNull @Positive Long variantId,
      @Schema(nullable = true, description = BranchInputs.OR_THE_FIRST)
          @JsonDeserialize(using = BranchInputs.Id.class)
          @Positive
          Long branchId,
      @NotNull BigDecimal counted,
      @NotNull @DecimalMin("0") @Digits(integer = 11, fraction = 3) BigDecimal expectedCommitted) {
    Requests.OpeningCount toRequest() {
      return new Requests.OpeningCount(
          variantId, BranchInputs.named(branchId), counted, expectedCommitted);
    }
  }

  /**
   * Stock moved by hand. The reason says which way, so a quantity has no sign; its bounds depend on
   * the product's unit and on what is on hand: {@code StockRules} has them.
   */
  public record StockAdjustment(
      @Schema(nullable = true, description = BranchInputs.OR_THE_FIRST)
          @JsonDeserialize(using = BranchInputs.Id.class)
          @Positive
          Long branchId,
      @NotNull
          @Schema(
              enumeration = {"received", "returned", "damaged", "spoiled", "lost", "own_use"})
          String reason,
      @NotNull BigDecimal quantity,
      @Size(max = StockRules.MAX_NOTE) @Storable String note,
      @NotNull UUID idempotencyKey) {
    Requests.Adjustment toRequest() {
      return new Requests.Adjustment(reason, quantity, note, idempotencyKey);
    }
  }

  /**
   * Goods that come in into a lot: the code, the date or both are off the pack. {@code LotRules}
   * says that one of them is there and which dates are taken.
   */
  public record LotReceipt(
      @Schema(nullable = true, description = BranchInputs.OR_THE_FIRST)
          @JsonDeserialize(using = BranchInputs.Id.class)
          @Positive
          Long branchId,
      @NotNull @Schema(enumeration = {"received", "returned"}) String reason,
      @NotNull BigDecimal quantity,
      @Size(max = LotRules.MAX_CODE) @Storable String code,
      @Schema(
              implementation = String.class,
              format = "date",
              nullable = true,
              description = "The last day it is good, null for none")
          @JsonDeserialize(using = DayDeserializer.class)
          LocalDate expiresOn,
      @Size(max = StockRules.MAX_NOTE) @Storable String note,
      @NotNull UUID idempotencyKey) {
    Requests.LotReceipt toRequest() {
      return new Requests.LotReceipt(reason, quantity, code, expiresOn, note, idempotencyKey);
    }
  }

  /** Goods on hand put into a lot, named as {@link LotReceipt} names it. */
  public record LotSort(
      @Schema(nullable = true, description = BranchInputs.OR_THE_FIRST)
          @JsonDeserialize(using = BranchInputs.Id.class)
          @Positive
          Long branchId,
      @NotNull BigDecimal quantity,
      @Size(max = LotRules.MAX_CODE) @Storable String code,
      @Schema(
              implementation = String.class,
              format = "date",
              nullable = true,
              description = "The last day it is good, null for none")
          @JsonDeserialize(using = DayDeserializer.class)
          LocalDate expiresOn,
      @Size(max = StockRules.MAX_NOTE) @Storable String note,
      @NotNull UUID idempotencyKey) {
    Requests.LotSort toRequest() {
      return new Requests.LotSort(quantity, code, expiresOn, note, idempotencyKey);
    }
  }

  /** What a lot should have been named: its whole code and date, not only the one that changes. */
  public record LotCorrection(
      @Size(max = LotRules.MAX_CODE) @Storable String code,
      @Schema(
              implementation = String.class,
              format = "date",
              nullable = true,
              description = "The last day it is good, null for none")
          @JsonDeserialize(using = DayDeserializer.class)
          LocalDate expiresOn) {
    Requests.LotCorrection toRequest() {
      return new Requests.LotCorrection(code, expiresOn);
    }
  }

  /** Goods written off from one lot; {@code LotRules} refuses more than it has. */
  public record LotRemoval(
      @NotNull @Schema(enumeration = {"damaged", "spoiled", "lost", "own_use"}) String reason,
      @NotNull BigDecimal quantity,
      @Size(max = StockRules.MAX_NOTE) @Storable String note,
      @NotNull UUID idempotencyKey) {
    Requests.Adjustment toRequest() {
      return new Requests.Adjustment(reason, quantity, note, idempotencyKey);
    }
  }

  /**
   * Stock counted again, with what was shown as on hand, below 0 when more was delivered than was
   * counted. {@code StockRules} has the bounds of the count.
   */
  public record StockCount(
      @Schema(nullable = true, description = BranchInputs.OR_THE_FIRST)
          @JsonDeserialize(using = BranchInputs.Id.class)
          @Positive
          Long branchId,
      @NotNull BigDecimal counted,
      @NotNull @Digits(integer = 11, fraction = 3) BigDecimal expectedOnHand,
      @Size(max = StockRules.MAX_NOTE) @Storable String note,
      @NotNull UUID idempotencyKey) {
    Requests.StockCount toRequest() {
      return new Requests.StockCount(counted, expectedOnHand, note, idempotencyKey);
    }
  }

  /** One lot counted again, with what was shown as in it. */
  public record LotCount(
      @NotNull BigDecimal counted,
      @NotNull @DecimalMin("0") @Digits(integer = 11, fraction = 3) BigDecimal expectedOnHand,
      @Size(max = StockRules.MAX_NOTE) @Storable String note,
      @NotNull UUID idempotencyKey) {
    Requests.StockCount toRequest() {
      return new Requests.StockCount(counted, expectedOnHand, note, idempotencyKey);
    }
  }

  /** How little available is a reason to order again, or null for no reorder point. */
  public record ReorderPoint(
      @Schema(nullable = true, description = BranchInputs.OR_THE_FIRST)
          @JsonDeserialize(using = BranchInputs.Id.class)
          @Positive
          Long branchId,
      @Schema(nullable = true) BigDecimal reorderPoint) {}

  /** The message of an import with too few or too many rows. */
  private static final String IMPORT_ROWS = "Send 1 to 500 rows";

  /** A file of products: each row is the body of a single create, checked the same way. */
  public record ProductImport(
      @NotNull UUID idempotencyKey,
      @NotNull(message = IMPORT_ROWS) @Size(min = 1, max = 500, message = IMPORT_ROWS)
          List<@NotNull @Valid Product> rows) {
    List<Requests.Product> toRequests() {
      return rows.stream().map(Product::toRequest).toList();
    }
  }

  /**
   * The address of a staff invitation. Every constraint says the same thing, so the one message
   * never depends on which fails first and never repeats the address.
   */
  public record Invitation(
      @NotBlank(message = InvitationAddress.MESSAGE)
          @Size(max = 254, message = InvitationAddress.MESSAGE)
          @Storable(message = InvitationAddress.MESSAGE)
          @InvitationAddress
          String email) {
    /** The address as stored and matched; the constraints have already accepted its form. */
    String canonical() {
      return InvitationRules.canonical(email).orElseThrow();
    }
  }

  public record Reseller(@NotBlank @Size(max = 80) @Storable String name, @NotBlank String mobile) {
    Requests.Reseller toRequest() {
      return new Requests.Reseller(name, mobile);
    }
  }

  /** A file of resellers: each row is the body of a single create, checked the same way. */
  public record ResellerImport(
      @Schema(nullable = true, description = BranchInputs.OR_THE_ONLY)
          @JsonDeserialize(using = BranchInputs.Id.class)
          @Positive
          Long branchId,
      @NotNull UUID idempotencyKey,
      @NotNull(message = IMPORT_ROWS) @Size(min = 1, max = 500, message = IMPORT_ROWS)
          List<@NotNull @Valid Reseller> rows) {
    List<Requests.Reseller> toRequests() {
      return rows.stream().map(Reseller::toRequest).toList();
    }
  }

  /** A whole recipe, replacing the one before. {@code StockRules} has the bounds of what it takes. */
  public record Recipe(
      @NotNull BigDecimal yield,
      @NotNull
          @Size(
              min = 1,
              max = RecipeRules.MAX_LINES,
              message = "Use 1 to " + RecipeRules.MAX_LINES + " ingredients")
          List<@NotNull @Valid RecipeLine> lines) {
    Requests.Recipe toRequest() {
      return new Requests.Recipe(
          yield,
          lines.stream()
              .map(l -> new Requests.RecipeLine(l.ingredientVariantId(), l.quantity()))
              .toList());
    }
  }

  /** An ingredient, by its variant, and how much of it a batch takes. */
  public record RecipeLine(
      @NotNull(message = "Choose an ingredient") @Positive Long ingredientVariantId,
      @NotNull BigDecimal quantity) {}

  /**
   * What was made of a variant and what went in. Who made it, when, and what the recipe asked for
   * are the server's to say. {@code StockRules} has the bounds of both amounts.
   */
  public record ProductionRecord(
      @Schema(nullable = true, description = BranchInputs.OR_THE_ONLY)
          @JsonDeserialize(using = BranchInputs.Id.class)
          @Positive
          Long branchId,
      @NotNull @Positive Long variantId,
      @NotNull BigDecimal produced,
      @Schema(
              implementation = String.class,
              format = "date",
              nullable = true,
              description = "The delivery date it was made for, null for none")
          @JsonDeserialize(using = DayDeserializer.class)
          LocalDate forDate,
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
          LocalDate expiresOn,
      @NotNull
          @Size(
              max = RecipeRules.MAX_LINES,
              message = "Use at most " + RecipeRules.MAX_LINES + " ingredients")
          List<@NotNull @Valid UsedIngredient> lines,
      @NotNull UUID idempotencyKey) {
    Requests.ProductionRecord toRequest() {
      return new Requests.ProductionRecord(
          BranchInputs.named(branchId),
          variantId,
          produced,
          forDate,
          lotCode,
          expiresOn,
          lines.stream()
              .map(l -> new Requests.UsedIngredient(l.ingredientVariantId(), l.used()))
              .toList(),
          idempotencyKey);
    }
  }

  /** An ingredient, by its variant, and how much of it went in. */
  public record UsedIngredient(
      @NotNull(message = "Choose an ingredient") @Positive Long ingredientVariantId,
      @NotNull BigDecimal used) {}

  /** A line of an order or a quote: a selling unit, and how many of it. */
  public record Line(
      @NotNull @Positive Long sellingUnitId,
      @NotNull
          @DecimalMin(value = "0.001", message = "Use at least 0.001")
          @DecimalMax(value = "9999", message = "Use at most 9999")
          @Digits(
              integer = 4,
              fraction = 3,
              message = "Use up to 3 decimal places and no more than 9999")
          BigDecimal quantity) {
    Requests.Line toRequest() {
      return new Requests.Line(sellingUnitId, quantity);
    }
  }

  public record Place(
      @NotEmpty @Size(max = 50) List<@NotNull @Valid Line> lines,
      @Size(max = 500) @Storable String note,
      @NotNull UUID idempotencyKey) {
    List<Requests.Line> requestedLines() {
      return lines.stream().map(Line::toRequest).toList();
    }
  }

  public record Deliver(@NotNull Boolean paid) {}

  public record PriceTier(@NotBlank @Size(max = 80) @Storable String name, Boolean active) {}

  public record TierPrice(
      @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2)
          BigDecimal price) {}

  public record ResellerTier(@Positive Long priceTierId) {}

  /**
   * A new quote. Prices, number, status and delivery date come from the server: lines are priced
   * for the reseller as an order placed now would be.
   */
  public record Quote(
      @NotNull @Positive Long resellerId,
      @NotEmpty @Size(max = 50) List<@NotNull @Valid Line> lines,
      @Size(max = 500) @Storable String note,
      @NotNull
          @org.eclipse.microprofile.openapi.annotations.media.Schema(
              description = "Last day the reseller can accept, in the business timezone")
          LocalDate expiresOn) {
    List<Requests.Line> requestedLines() {
      return lines.stream().map(Line::toRequest).toList();
    }
  }

  public record AcceptQuote(@NotNull UUID idempotencyKey) {}

  /**
   * What was received of one line of the order, by its selling unit; the ordered quantity and the
   * price come from the order.
   */
  public record DiscrepancyLine(
      @NotNull @Positive Long sellingUnitId,
      @NotNull
          @DecimalMin(value = "0", message = "Use 0 or more")
          @DecimalMax(value = "9999", message = "Use at most 9999")
          @Digits(
              integer = 4,
              fraction = 3,
              message = "Use up to 3 decimal places and no more than 9999")
          BigDecimal receivedQuantity) {
    Requests.ReceivedLine toRequest() {
      return new Requests.ReceivedLine(sellingUnitId, receivedQuantity);
    }
  }

  public record Discrepancy(
      @NotEmpty @Size(max = 50) List<@NotNull @Valid DiscrepancyLine> lines,
      @Size(max = 500) @Storable String note,
      @NotNull UUID idempotencyKey) {
    List<Requests.ReceivedLine> requestedLines() {
      return lines.stream().map(DiscrepancyLine::toRequest).toList();
    }
  }

  public record Resolve(@Size(max = 500) @Storable String note) {
    /** The note of an optional body: none when no body was sent. */
    static String noteOf(Resolve input) {
      return input == null ? null : input.note();
    }
  }
}
