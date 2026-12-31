package ph.com.ridgewell.county.domain;

/** An order as its business sees it: with the branch it was placed at, which no reseller is told. */
public record OwnerOrder(Results.Order order, long branchId) {}
