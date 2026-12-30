package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * A movement a person asks for, under a key, of the goods of one variant that are in no lot or of
 * one of its lots. Lock order: the product, shared, then the variant's level.
 */
@ApplicationScoped
class StockMoves {
  @Inject Clock clock;
  @Inject StockLevels levels;

  /** The key of a request that moves stock, with what the movement says of why. */
  record Key(UUID id, StockRules.Reason reason, String note) {
    /** With a note as it was typed, null for none. */
    static Key of(UUID id, StockRules.Reason reason, String note) {
      return new Key(id, reason, note == null ? "" : note.trim());
    }

    /** The change this asks for, by this much, below 0 for less. */
    StockLevels.Change change(BigDecimal by) {
      return StockLevels.Change.byHand(reason, by, note, id);
    }

    private boolean wrote(StockMovement movement) {
      return movement.reason.equals(reason.wire()) && movement.note.equals(note);
    }
  }

  /**
   * The movement of a request, made now or, for a replay, when its key was first used, and the
   * time this request was answered.
   */
  record Moved(boolean replay, StockMovement movement, Instant at) {}

  /**
   * Moves a variant of a product held for sharing. The key is read under the level's lock and
   * before every other refusal, so a replay is answered whatever became of the stock since: with
   * the movement the key wrote, to the request that wrote it and to no other. The clock is read
   * once the level is held.
   *
   * @param same whether a movement for this reason and note is of the same goods and as many
   */
  Moved move(
      Product product,
      long variantId,
      Key key,
      Predicate<StockMovement> same,
      BiFunction<StockLevel, Instant, StockMovement> making) {
    var level = levels.held(product.tenantId, List.of(variantId)).getFirst();
    var spent = levels.spent(product.tenantId, key.id()).orElse(null);
    if (spent != null) {
      if (spent.variantId != variantId || !key.wrote(spent) || !same.test(spent))
        throw Refusal.conflict("Idempotency key already used");
      return new Moved(true, spent, Times.now(clock));
    }
    checkTracked(product);
    Instant at = Times.now(clock);
    return new Moved(false, making.apply(level, at), at);
  }

  /** The product of a variant of the business, held for sharing: its tracking cannot change now. */
  static Product productOf(long tenantId, long variantId) {
    long productId =
        ProductVariant.productOf(tenantId, variantId).orElseThrow(Refusal::notFound);
    return Product.inTenant(tenantId, productId, PESSIMISTIC_READ).orElseThrow(Refusal::notFound);
  }

  static void checkTracked(Product product) {
    if (!product.stockTracked) throw Refusal.conflict("Stock is not tracked for this product");
  }

  /** Whether a quantity of the product may have decimals. */
  static boolean fractional(Product product) {
    return Unit.<Unit>findById(product.unitId).fractional;
  }

  /** What a rule answers, or its refusal beside the field. */
  static BigDecimal within(String field, Supplier<BigDecimal> rule) {
    try {
      return rule.get();
    } catch (IllegalArgumentException e) {
      throw Refusal.field(field, e.getMessage());
    }
  }
}
