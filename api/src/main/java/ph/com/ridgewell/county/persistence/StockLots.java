package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.TypedQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * The lots under the levels of a business's variants (ADR 0025), read. Whoever changes one holds
 * its level first; {@link StockLevels} is the only writer.
 */
@ApplicationScoped
class StockLots {
  /** {@link LotRules#expired} of a lot {@code t}, said again for the database to sum and page by. */
  static final String EXPIRED = "t.expiresOn < :today";

  private static final String HELD =
      "select s.variantId, sum(t.onHand) from StockLot t"
          + " join StockLevel s on s.tenantId = t.tenantId and s.id = t.levelId"
          + " where t.tenantId = :tenant and s.variantId in :variants and t.onHand > 0";

  private static final String BY_VARIANT = " group by s.variantId";

  private static final String VARIANT =
      "select s.variantId from StockLot t"
          + " join StockLevel s on s.tenantId = t.tenantId and s.id = t.levelId"
          + " where t.tenantId = :tenant and t.id = :lot";

  /** The database compares the code, as the unique index of a level's lots does. */
  private static final String SAME =
      "lower(code) = lower(?2) and expiresOn is not distinct from ?3";

  /** The lot of a held level that this names, made with nothing in it when there is none yet. */
  StockLot named(StockLevel level, LotRules.Identity identity, Instant at) {
    return StockLot.<StockLot>find(
            "levelId = ?1 and " + SAME, level.id, identity.code(), identity.expiresOn())
        .firstResultOptional()
        .orElseGet(() -> made(level, identity, at));
  }

  /** The variant a lot of the business is of. Only ids are read: the lot is loaded once held. */
  Optional<Long> variantOf(long tenantId, long lotId) {
    return StockLot.getEntityManager()
        .createQuery(VARIANT, Long.class)
        .setParameter("tenant", tenantId)
        .setParameter("lot", lotId)
        .getResultStream()
        .findFirst();
  }

  /**
   * Whether this names a lot of a movement; it names none when the movement is of no lot. The lot
   * is read as it is named now, so what named it before a correction no longer does.
   */
  boolean names(LotRules.Identity identity, StockMovement movement) {
    return StockLot.count(
            "id = ?1 and " + SAME, movement.lotId, identity.code(), identity.expiresOn())
        > 0;
  }

  /** Gives a lot of a held level another code and date, unless another of its lots has them. */
  void rename(StockLot lot, LotRules.Identity identity) {
    long others =
        StockLot.count(
            "levelId = ?1 and " + SAME + " and id <> ?4",
            lot.levelId,
            identity.code(),
            identity.expiresOn(),
            lot.id);
    if (others > 0) throw Refusal.conflict("Another lot has this code and date");
    lot.code = identity.code();
    lot.expiresOn = identity.expiresOn();
  }

  private static StockLot made(StockLevel level, LotRules.Identity identity, Instant at) {
    var lot = new StockLot();
    lot.tenantId = level.tenantId;
    lot.levelId = level.id;
    lot.code = identity.code();
    lot.expiresOn = identity.expiresOn();
    lot.createdAt = at;
    lot.persist();
    return lot;
  }

  /** The lots of a held level that hold stock, the oldest first. */
  List<StockLot> open(StockLevel level) {
    return StockLot.list("levelId = ?1 and onHand > 0 order by id", level.id);
  }

  /** How many lots of a held level hold stock. */
  long withStock(StockLevel level) {
    return StockLot.count("levelId = ?1 and onHand > 0", level.id);
  }

  /** How much of each of these variants is in lots; one with no lot with stock is not in it. */
  Map<Long, BigDecimal> inLots(long tenantId, Collection<Long> variants) {
    return StockLevels.sums(held("", tenantId, variants));
  }

  /** How much of each of these variants is expired on this day; one with none is not in it. */
  Map<Long, BigDecimal> expired(long tenantId, Collection<Long> variants, LocalDate today) {
    return StockLevels.sums(
        held(" and " + EXPIRED, tenantId, variants).setParameter("today", today));
  }

  /** What each variant has in its lots that meet a condition of the code's own. */
  private static TypedQuery<Object[]> held(
      String condition, long tenantId, Collection<Long> variants) {
    return StockLot.getEntityManager()
        .createQuery(HELD + condition + BY_VARIANT, Object[].class)
        .setParameter("tenant", tenantId)
        .setParameter("variants", variants);
  }
}
