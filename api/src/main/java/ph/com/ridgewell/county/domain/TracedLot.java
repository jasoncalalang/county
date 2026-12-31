package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.util.List;

/** A lot, with where else the goods of its variant, code and expiry date are or were. */
public record TracedLot(Results.LotDetail lot, List<AlsoAt> alsoAt) {
  /** The lot at another branch, one with nothing left too. */
  public record AlsoAt(long branchId, long lotId, BigDecimal onHand) {}
}
