package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.List;
import ph.com.ridgewell.county.domain.Purchases;

/** What is read of the suppliers and of what is ordered of them (plan PI14). It locks nothing. */
@ApplicationScoped
public class PurchaseLists {
  @Inject Tenants tenants;

  /** Every supplier of the business, retired ones too, by name; there are few enough for one list. */
  @Transactional
  public List<Purchases.Supplier> suppliers(String subject) {
    return Supplier.<Supplier>list(
            "tenantId = ?1 order by lower(name), id", tenants.caller(subject).tenantId())
        .stream()
        .map(PurchaseLists::supplier)
        .toList();
  }

  static Purchases.Supplier supplier(Supplier s) {
    return new Purchases.Supplier(
        s.id, s.name, s.contactName, s.mobile, s.email, s.address, s.note, s.active);
  }
}
