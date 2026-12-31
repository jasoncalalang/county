package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalTime;
import ph.com.ridgewell.county.domain.Requests;

/**
 * A place the business delivers from, with a cut-off, delivery days and stock of its own (ADR
 * 0024). The first, which a trigger writes with the business, is the one with the lowest id.
 */
@Entity
@Table(name = "branch")
public class Branch extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  public String name;
  public LocalTime cutoff;

  /** Weekdays, 1 Monday to 7 Sunday. */
  @Column(name = "delivery_days")
  public Integer[] deliveryDays;

  /** Whether it is open; a closed one is kept for what names it. */
  public boolean active = true;

  @Column(name = "created_at")
  public Instant createdAt;

  /** Sets the cut-off and delivery days a settings form carries, or throws its field errors. */
  void applySettings(Requests.Settings input) {
    cutoff = Business.cutoff(input.cutoff());
    deliveryDays = input.deliveryDays().toArray(Integer[]::new);
  }
}
