package ph.com.ridgewell.county.persistence;

import java.io.Serializable;
import java.util.Objects;

/** The key of a table with one row for a member of a business. */
public class MemberKey implements Serializable {
  public long tenantId;
  public long userId;

  @Override
  public boolean equals(Object o) {
    return o instanceof MemberKey k && tenantId == k.tenantId && userId == k.userId;
  }

  @Override
  public int hashCode() {
    return Objects.hash(tenantId, userId);
  }
}
