package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.InvitationRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;

/**
 * The invited person's side of staff invitations (ADR 0022). A person is identified by what the
 * verified token of the request says, never by anything the request sends: the address it may
 * claim comes from {@link InvitationRules#claimable}, and nothing here reads a stored email.
 */
@ApplicationScoped
public class Invitations {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;
  @Inject Identities identities;

  /**
   * The unexpired invitations the token can claim, oldest first, each with the inviting
   * business's name and nothing else of that business. A token that can claim no address, because
   * it is unverified or Google is not authoritative for it, sees none: the answer is the same as
   * for an address nobody invited.
   */
  @Transactional
  public List<Results.OpenInvitation> open(Requests.TokenEmail token) {
    var address = InvitationRules.claimable(token);
    if (address.isEmpty()) return List.of();
    Instant now = Times.now(clock);
    return StaffInvitation.getEntityManager()
        .createQuery(
            "select i.id, b.name, i.invitedAt, i.expiresAt from StaffInvitation i"
                + " join Business b on b.id = i.tenantId where i.email = ?1"
                + " order by i.invitedAt, i.id",
            Object[].class)
        .setParameter(1, address.get())
        .getResultList()
        .stream()
        .filter(row -> !InvitationRules.expired((Instant) row[3], now))
        .map(
            row ->
                new Results.OpenInvitation(
                    (Long) row[0], (String) row[1], (Instant) row[2], (Instant) row[3]))
        .toList();
  }

  /**
   * Joins the signed-in user to the business that invited the token's address, and deletes the
   * invitation, in one transaction. The membership is the user behind {@code subject}: the address
   * is read once, here, and never again. The token's name and email are recorded on the user as
   * {@code GET /me} records them, so the owner sees who joined even if they never open the
   * dashboard; a refusal rolls that back with everything else.
   *
   * <p>Locks follow ADR 0015. The first lock is the per-identity advisory lock a first sign-in
   * and {@code POST /tenants} also take, so a user cannot join and create at once and two joins by
   * one user run one after the other. Then the invitation, locked for writing: a cancel that
   * committed while this waited leaves nothing, and this is a 404. None of the canonical four is
   * locked. A caller who owns or belongs to a business is a 409 whatever the id; an unclaimable
   * token, an unknown, expired, cancelled or another person's invitation is one 404.
   */
  @Transactional
  public void accept(String subject, Requests.TokenEmail token, long id) {
    var user = identities.user(subject, token.name(), token.email());
    if (tenants.memberOf(user.id).isPresent())
      throw Refusal.conflict("You already belong to a business");
    String address = InvitationRules.claimable(token).orElseThrow(Refusal::notFound);
    var invitation = StaffInvitation.lockedById(id).orElseThrow(Refusal::notFound);
    Instant at = Times.now(clock);
    if (!invitation.email.equals(address) || InvitationRules.expired(invitation.expiresAt, at))
      throw Refusal.notFound();
    var member = new StaffMember();
    member.tenantId = invitation.tenantId;
    member.userId = user.id;
    member.invitedByUserId = invitation.invitedByUserId;
    member.joinedAt = at;
    member.persist();
    long invitationId = invitation.id;
    invitation.delete();
    StaffMember.flush();
    // No caller could be resolved before the join: the membership just written is the caller.
    auditLog.record(
        new Caller(user.id, member.tenantId, Role.STAFF),
        at,
        Audit.Action.STAFF_JOINED,
        Audit.Target.invitation(invitationId),
        List.of());
  }
}
