package ph.com.ridgewell.county.domain;

/** What a user is in a business. It never changes, and no request, session or token names it. */
public enum Role implements Wire {
  OWNER,
  STAFF
}
