package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Goods that go from one branch to another in one step (ADR 0024, Decision 6). */
public final class StockTransfers {
  private StockTransfers() {}

  /** What is to go where, with a note, null for none. */
  public record Request(
      long fromBranchId,
      long toBranchId,
      String note,
      List<Line> lines,
      List<LotLine> lotLines,
      UUID idempotencyKey) {
    /** The note as it is kept: trimmed, and empty for none. */
    public String keptNote() {
      return note == null ? "" : note.trim();
    }
  }

  /** So much of a variant that is in no lot, in its base unit. */
  public record Line(long variantId, BigDecimal quantity) {}

  /** So much of a lot of the branch it goes from, in the base unit of its variant. */
  public record LotLine(long lotId, BigDecimal quantity) {}

  /** A transfer that was made, by whom, with what went, in the order it was sent. */
  public record Transfer(
      long id,
      long fromBranchId,
      long toBranchId,
      Instant at,
      String note,
      String actorName,
      Role actorRole,
      List<MovedLine> lines) {}

  /**
   * What went, under the names of now. The lot is the one it was taken from, null for goods in none,
   * whose code is then empty.
   */
  public record MovedLine(
      long variantId,
      String productName,
      String variantLabel,
      String unitName,
      BigDecimal quantity,
      Long lotId,
      String lotCode,
      LocalDate expiresOn) {}
}
