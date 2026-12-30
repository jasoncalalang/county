package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Money;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.VariantRules;

/**
 * The sizes or kinds a product comes in (ADR 0020). Every product has at least one, whose label
 * may be empty while it is the only one. They are guarded by their product's lock (ADR 0013).
 */
@ApplicationScoped
public class Variants {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject SellingUnits sellingUnits;
  @Inject Tenants tenants;

  /**
   * Adds a variant, sold by the product's base unit at the price sent, under the product's write
   * lock: of two at once the second sees the one the first added.
   */
  @Transactional
  public Results.Variant create(String subject, long productId, Requests.NewVariant input) {
    var caller = tenants.caller(subject);
    var product =
        Product.inTenant(caller.tenantId(), productId, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    var label = VariantRules.label(input.label());
    var variants = of(product.tenantId, List.of(productId)).get(productId);
    checkSeen(label, variants.size() + 1);
    check(label, variants);
    var price = Money.price(input.price());
    var added = add(product, label, price);
    auditLog.record(
        caller,
        Times.now(clock),
        Audit.Action.VARIANT_CREATED,
        Audit.Target.variant(productId, added.id()),
        AuditChanges.created(added, price));
    return added;
  }

  /**
   * Renames, retires or restores a variant. What it is sold by is not changed, and a line already
   * written keeps the label it had.
   */
  @Transactional
  public Results.Variant update(String subject, long productId, long id, Requests.Variant input) {
    var caller = tenants.caller(subject);
    var product =
        Product.inTenant(caller.tenantId(), productId, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    var variant = ProductVariant.of(product, id).orElseThrow(Refusal::notFound);
    var others =
        of(product.tenantId, List.of(productId)).get(productId).stream()
            .filter(v -> v.id() != id)
            .toList();
    var label = VariantRules.label(input.label());
    checkSeen(label, others.size() + 1);
    if (input.active()) checkFree(label, others);
    var before = view(variant);
    variant.label = label;
    variant.active = input.active();
    ProductVariant.flush();
    var saved = view(variant);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.VARIANT_UPDATED,
        Audit.Target.variant(productId, id),
        AuditChanges.variant(before, saved));
    return saved;
  }

  /** Gives a product one more variant, or its first, with its base selling unit at this price. */
  Results.Variant add(Product product, String label, BigDecimal price) {
    var variant = added(product, label);
    sellingUnits.addBase(product, variant, price);
    return view(variant);
  }

  /** Gives a product that is not for sale its first variant, with a base selling unit to match. */
  void addNotForSale(Product product) {
    sellingUnits.addUnpricedBase(product, added(product, ""));
  }

  private static ProductVariant added(Product product, String label) {
    var variant = new ProductVariant();
    variant.tenantId = product.tenantId;
    variant.productId = product.id;
    variant.label = label;
    variant.persist();
    return variant;
  }

  /** Refuses an empty label where a product has this many variants, unless that is one. */
  private static void checkSeen(String label, int variants) {
    if (!VariantRules.allows(label, variants))
      throw Refusal.field("label", "Give this variant a label: the product has more than one");
  }

  /** Refuses a label that cannot be one more variant's beside those a product has. */
  private static void check(String label, List<Results.Variant> variants) {
    if (variants.size() >= VariantRules.MAX_PER_PRODUCT)
      throw Refusal.conflict(
          "A product has at most " + VariantRules.MAX_PER_PRODUCT + " variants");
    if (variants.stream().anyMatch(v -> !VariantRules.allows(v.label(), variants.size() + 1)))
      throw Refusal.conflict("Give the existing variant a label first");
    checkFree(label, variants);
  }

  /** Refuses a label one of these variants has in use, ignoring case. */
  private static void checkFree(String label, List<Results.Variant> variants) {
    if (variants.stream().anyMatch(v -> v.active() && v.label().equalsIgnoreCase(label)))
      throw Refusal.conflict("An active variant already has this label");
  }

  /** The variants of each of these products of the business, retired ones too, by id. */
  Map<Long, List<Results.Variant>> of(long tenantId, Collection<Long> products) {
    return ProductVariant.<ProductVariant>list(
            "tenantId = ?1 and productId in ?2 order by id", tenantId, products)
        .stream()
        .map(Variants::view)
        .collect(Collectors.groupingBy(Results.Variant::productId));
  }

  /** The ids of the business's retired variants, which are neither listed nor ordered. */
  Set<Long> retired(long tenantId) {
    return ProductVariant.<ProductVariant>list("tenantId = ?1 and active = false", tenantId)
        .stream()
        .map(v -> v.id)
        .collect(Collectors.toSet());
  }

  private static Results.Variant view(ProductVariant v) {
    return new Results.Variant(v.id, v.productId, v.label, v.active);
  }
}
