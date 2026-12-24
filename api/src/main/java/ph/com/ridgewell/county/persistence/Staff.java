package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.InvitationRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/**
 * The owner's side of staff (ADR 0022): who the staff are and who is invited. One method per
 * action, each one transaction that resolves the caller again, so a removal between the filter and
 * here is still a 404.
 *
 * <p>Locks follow ADR 0015. Inviting locks the business for writing, then the address's invitation
 * if one exists, so two invites cannot both take the last place. {@code staff_member} is not a
 * lock target. The business is the first row read, and nothing here locks one of the canonical
 * four after an added target.
 */
@ApplicationScoped
public class Staff {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** An invitation and whether it was an existing one renewed, not a new one. */
  public record Invited(boolean renewed, Results.StaffInvitation invitation) {}

  /** The staff by when they joined and the invitations by when they were sent, oldest first. */
  @Transactional
  public Results.Staff list(String subject) {
    long tenant = tenants.caller(subject).tenantId();
    List<Results.StaffMember> staff =
        StaffMember.getEntityManager()
            .createQuery(
                "select m.id, u.displayName, u.email, m.joinedAt from StaffMember m"
                    + " join AppUser u on u.id = m.userId where m.tenantId = ?1"
                    + " order by m.joinedAt, m.id",
                Object[].class)
            .setParameter(1, tenant)
            .getResultList()
            .stream()
            .map(
                row ->
                    new Results.StaffMember(
                        (Long) row[0], (String) row[1], (String) row[2], (Instant) row[3]))
            .toList();
    List<Results.StaffInvitation> invitations =
        StaffInvitation.<StaffInvitation>list("tenantId = ?1 order by invitedAt, id", tenant)
            .stream()
            .map(Staff::view)
            .toList();
    return new Results.Staff(staff, invitations);
  }

  /**
   * Invites a canonical address: renews its invitation if the business has one, else adds one
   * while the business has fewer than the most people it may. No user is created or looked up, so
   * the answer is the same for every address.
   */
  @Transactional
  public Invited invite(String subject, String address) {
    var caller = tenants.caller(subject);
    lockBusiness(caller.tenantId());
    var existing = StaffInvitation.lockedByAddress(caller.tenantId(), address);
    Instant at = Times.now(clock);
    var invited =
        existing.isPresent()
            ? new Invited(true, renew(existing.get(), caller.userId(), at))
            : new Invited(false, addWithRoom(caller, address, at));
    auditLog.record(
        caller,
        at,
        Audit.Action.STAFF_INVITED,
        Audit.Target.invitation(invited.invitation().id()),
        List.of());
    return invited;
  }

  private static Results.StaffInvitation addWithRoom(Caller caller, String address, Instant at) {
    requireRoomFor(caller.tenantId());
    return add(caller.tenantId(), caller.userId(), address, at);
  }

  /** The first read of the business row, so concurrent invites count one after the other. */
  private static void lockBusiness(long tenant) {
    Business.findById(tenant, PESSIMISTIC_WRITE);
  }

  /**
   * Staff and invitations are counted in one statement, so one snapshot answers for both: a join
   * does not take the business lock, and two statements could see it as staff in neither count.
   */
  private static long peopleIn(long tenant) {
    return ((Number)
            StaffMember.getEntityManager()
                .createNativeQuery(
                    "SELECT (SELECT count(*) FROM staff_member WHERE tenant_id = ?1)"
                        + " + (SELECT count(*) FROM staff_invitation WHERE tenant_id = ?1)")
                .setParameter(1, tenant)
                .getSingleResult())
        .longValue();
  }

  private static void requireRoomFor(long tenant) {
    long people = peopleIn(tenant);
    if (people >= InvitationRules.MAX_PEOPLE)
      throw Refusal.conflict(
          "A business can have at most " + InvitationRules.MAX_PEOPLE + " staff and open invitations");
  }

  /**
   * Deletes one of the caller's business's invitations, expired or not, or is a 404: another
   * business's invitation and an unknown id are the same answer. The delete takes the invitation's
   * row lock and no other.
   */
  @Transactional
  public void cancel(String subject, long id) {
    var caller = tenants.caller(subject);
    if (StaffInvitation.delete("tenantId = ?1 and id = ?2", caller.tenantId(), id) == 0)
      throw Refusal.notFound();
    cancelled(caller, Times.now(clock), id);
  }

  private void cancelled(Caller caller, Instant at, long invitation) {
    auditLog.record(
        caller,
        at,
        Audit.Action.STAFF_INVITATION_CANCELLED,
        Audit.Target.invitation(invitation),
        List.of());
  }

  /**
   * Removes one of the caller's business's staff members, or is a 404: another business's staff
   * row, the owner's user id (the owner is not a staff row) and an unknown id are the same answer.
   * The member's access ends with this transaction, because every call reads membership again. The
   * same transaction withdraws the business's invitations for the address county last saw for
   * them, so one sent after they joined cannot bring them back.
   *
   * <p>Locks follow ADR 0015: the staff row, then at most one invitation row (an address has one
   * invitation per business), the last target in the order, and nothing is requested while an
   * invitation is held. A join holds the invitation first and inserts a staff row of its own user,
   * which this does not wait for, so the two cannot deadlock; invite and cancel hold the business
   * and the invitation, or the invitation alone, in the same order.
   */
  @Transactional
  public void remove(String subject, long id) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    long user = deleteMember(tenant, id).orElseThrow(Refusal::notFound);
    List<Long> withdrawn =
        InvitationRules.canonical(AppUser.<AppUser>findById(user).email)
            .map(address -> deleteInvitations(tenant, address))
            .orElse(List.of());
    Instant at = Times.now(clock);
    auditLog.record(caller, at, Audit.Action.STAFF_REMOVED, Audit.Target.staff(user), List.of());
    for (long invitation : withdrawn) cancelled(caller, at, invitation);
  }

  /** Deletes the business's invitations for an address and says which they were. */
  private static List<Long> deleteInvitations(long tenant, String address) {
    return StaffInvitation.getEntityManager()
        .createNativeQuery(
            "DELETE FROM staff_invitation WHERE tenant_id = ?1 AND email = ?2 RETURNING id")
        .setParameter(1, tenant)
        .setParameter(2, address)
        .getResultStream()
        .map(invitation -> ((Number) invitation).longValue())
        .toList();
  }

  /** Deletes the business's staff row, if there is one, and says whose it was. */
  private static Optional<Long> deleteMember(long tenant, long id) {
    return StaffMember.getEntityManager()
        .createNativeQuery(
            "DELETE FROM staff_member WHERE tenant_id = ?1 AND id = ?2 RETURNING user_id")
        .setParameter(1, tenant)
        .setParameter(2, id)
        .getResultStream()
        .map(user -> ((Number) user).longValue())
        .findFirst();
  }

  private static Results.StaffInvitation renew(StaffInvitation invitation, long userId, Instant at) {
    invitation.invitedByUserId = userId;
    invitation.invitedAt = at;
    invitation.expiresAt = at.plus(InvitationRules.LIFETIME);
    StaffInvitation.flush();
    return view(invitation);
  }

  private static Results.StaffInvitation add(long tenant, long userId, String address, Instant at) {
    var invitation = new StaffInvitation();
    invitation.tenantId = tenant;
    invitation.email = address;
    invitation.invitedByUserId = userId;
    invitation.invitedAt = at;
    invitation.expiresAt = at.plus(InvitationRules.LIFETIME);
    invitation.persist();
    StaffInvitation.flush();
    return view(invitation);
  }

  private static Results.StaffInvitation view(StaffInvitation invitation) {
    return new Results.StaffInvitation(
        invitation.id, invitation.email, invitation.invitedAt, invitation.expiresAt);
  }
}
