package ph.com.ridgewell.county.domain;

import java.util.Optional;

/** The least a caller must be to call an operation. */
public enum Access {
  SIGNED_IN,
  MEMBER,
  OWNER;

  public enum Verdict {
    ALLOWED,
    NOT_A_MEMBER,
    OWNER_ONLY
  }

  /** What this level makes of a caller whose role in their business is {@code role}, if any. */
  public Verdict verdict(Optional<Role> role) {
    if (this == SIGNED_IN) return Verdict.ALLOWED;
    if (role.isEmpty()) return Verdict.NOT_A_MEMBER;
    if (this == OWNER && role.get() != Role.OWNER) return Verdict.OWNER_ONLY;
    return Verdict.ALLOWED;
  }
}
