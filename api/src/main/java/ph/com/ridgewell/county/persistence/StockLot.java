package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Goods of a variant that came with one code and one expiry date (ADR 0025), under the variant's
 * level: it is read and written while that level is held and is no lock target. It is never
 * deleted, and its on hand is changed only by {@link StockLevels}.
 */
@Entity
@Table(name = "stock_lot")
public class StockLot extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "level_id")
  public long levelId;

  /** Empty for a lot that only has a date. */
  public String code;

  /** The last day it is good, or null for no date. */
  @Column(name = "expires_on")
  public LocalDate expiresOn;

  /** Never below 0. */
  @Column(name = "on_hand")
  public BigDecimal onHand = BigDecimal.ZERO;

  @Column(name = "created_at")
  public Instant createdAt;
}
