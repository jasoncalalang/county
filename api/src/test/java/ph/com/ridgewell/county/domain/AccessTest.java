package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The three access levels and what each makes of a caller, with no request and no database. */
class AccessTest {
  private static final Optional<Role> NOBODY = Optional.empty();
  private static final Optional<Role> STAFF = Optional.of(Role.STAFF);
  private static final Optional<Role> OWNER = Optional.of(Role.OWNER);

  @Test
  void signedInAllowsEveryoneIncludingACallerWithNoBusiness() {
    assertEquals(Access.Verdict.ALLOWED, Access.SIGNED_IN.verdict(NOBODY));
    assertEquals(Access.Verdict.ALLOWED, Access.SIGNED_IN.verdict(STAFF));
    assertEquals(Access.Verdict.ALLOWED, Access.SIGNED_IN.verdict(OWNER));
  }

  @Test
  void memberAllowsStaffAndOwnerAndRefusesNobodyAsNotAMember() {
    assertEquals(Access.Verdict.NOT_A_MEMBER, Access.MEMBER.verdict(NOBODY));
    assertEquals(Access.Verdict.ALLOWED, Access.MEMBER.verdict(STAFF));
    assertEquals(Access.Verdict.ALLOWED, Access.MEMBER.verdict(OWNER));
  }

  @Test
  void ownerAllowsTheOwnerRefusesStaffAsOwnerOnlyAndNobodyAsNotAMember() {
    assertEquals(Access.Verdict.NOT_A_MEMBER, Access.OWNER.verdict(NOBODY));
    assertEquals(Access.Verdict.OWNER_ONLY, Access.OWNER.verdict(STAFF));
    assertEquals(Access.Verdict.ALLOWED, Access.OWNER.verdict(OWNER));
  }

  @Test
  void aRoleIsOwnerOrStaffAndIsSpelledThatWayOnTheWire() {
    assertEquals(2, Role.values().length);
    assertEquals("owner", Role.OWNER.wire());
    assertEquals("staff", Role.STAFF.wire());
  }
}
