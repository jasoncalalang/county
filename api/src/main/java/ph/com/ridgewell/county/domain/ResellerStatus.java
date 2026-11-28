package ph.com.ridgewell.county.domain;

/** A reseller's status as the owner sees it: invited until the first order, then active. */
public enum ResellerStatus implements Wire {
  INVITED,
  ACTIVE,
  BLOCKED
}
