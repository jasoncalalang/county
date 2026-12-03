package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import ph.com.ridgewell.county.domain.InvitationRules;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * The invited person's side of staff invitations (ADR 0022). A person is identified by what the
 * verified token of the request says, never by anything the request sends: the address it may
 * claim comes from {@link InvitationRules#claimable}, and nothing here reads a stored email.
 */
@ApplicationScoped
public class Invitations {
  @Inject Clock clock;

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
   * invitation.
   */
  public void accept(String subject, Requests.TokenEmail token, long id) {
    throw new UnsupportedOperationException();
  }
}
