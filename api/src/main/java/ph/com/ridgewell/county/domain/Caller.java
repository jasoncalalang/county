package ph.com.ridgewell.county.domain;

/**
 * A signed-in user's place in a business: the ids and the role, read as nothing else. It is not a
 * {@link Results} record: it is never sent, so it has no view.
 */
public record Caller(long userId, long tenantId, Role role) {}
