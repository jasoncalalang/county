package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.hibernate.annotations.Immutable;

/** What came of a line of a purchase order, in the product's base unit, into one lot or into none. */
@Entity
@Immutable
@Table(name = "purchase_receipt_line")
public class PurchaseReceiptLine extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "receipt_id")
  public long receiptId;

  @Column(name = "po_line_id")
  public long poLineId;

  @Column(name = "base_quantity")
  public BigDecimal baseQuantity;

  /** As it was typed, empty for none: a later correction of the lot does not reach it. */
  @Column(name = "lot_code")
  public String lotCode = "";

  @Column(name = "expires_on")
  public LocalDate expiresOn;
}
