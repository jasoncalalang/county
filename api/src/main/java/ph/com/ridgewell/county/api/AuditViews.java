package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Results;

/** The wire form of the audit log. */
final class AuditViews {
  private AuditViews() {}

  static Views.AuditEntry entry(Results.AuditEntry e) {
    return new Views.AuditEntry(
        e.id(),
        WireTimes.instant(e.at()),
        e.action().wire(),
        e.actorName(),
        e.actorRole().wire(),
        e.productName(),
        e.tierName(),
        e.resellerName(),
        e.quoteNumber(),
        e.staffName(),
        e.invitationId(),
        e.unitName(),
        e.sellingUnitUnit(),
        e.variantLabel(),
        e.supplierName(),
        e.purchaseOrderNumber(),
        e.branchId(),
        e.changes().stream()
            .map(c -> new Views.AuditChange(c.field().wire(), c.from(), c.to()))
            .toList());
  }
}
