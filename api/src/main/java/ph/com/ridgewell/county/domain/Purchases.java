package ph.com.ridgewell.county.domain;

/**
 * What the services of purchasing take and answer (plan PI14): who the business buys from and what
 * it orders of them. They stand apart from {@link Requests} and {@link Results}, which are as big as
 * one file should be.
 */
public final class Purchases {
  private Purchases() {}

  /** Who the business buys from; the mobile and the email are null for none. */
  public record Supplier(
      long id,
      String name,
      String contactName,
      String mobile,
      String email,
      String address,
      String note,
      boolean active) {}

  /** What a supplier is saved with, as it was typed; null for what was left out. */
  public record SupplierDetails(
      String name,
      String contactName,
      String mobile,
      String email,
      String address,
      String note) {}
}
