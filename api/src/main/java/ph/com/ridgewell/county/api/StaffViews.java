package ph.com.ridgewell.county.api;

import java.util.List;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of the owner's staff and their invitations. */
final class StaffViews {
  private StaffViews() {}

  static Views.Staff staff(Results.Staff staff) {
    return new Views.Staff(
        staff.staff().stream().map(StaffViews::member).toList(),
        staff.invitations().stream().map(StaffViews::invitation).toList());
  }

  static Views.StaffInvitation invitation(Results.StaffInvitation invitation) {
    return new Views.StaffInvitation(
        invitation.id(),
        invitation.email(),
        WireTimes.instant(invitation.invitedAt()),
        WireTimes.instant(invitation.expiresAt()));
  }

  static List<Views.OpenInvitation> open(List<Results.OpenInvitation> invitations) {
    return invitations.stream()
        .map(
            i ->
                new Views.OpenInvitation(
                    i.id(),
                    i.businessName(),
                    WireTimes.instant(i.invitedAt()),
                    WireTimes.instant(i.expiresAt())))
        .toList();
  }

  private static Views.StaffMember member(Results.StaffMember member) {
    return new Views.StaffMember(
        member.id(), member.displayName(), member.email(), WireTimes.instant(member.joinedAt()));
  }
}
