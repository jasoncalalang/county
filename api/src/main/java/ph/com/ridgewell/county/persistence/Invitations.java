package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/** The invited person's side of staff invitations (ADR 0022). */
@ApplicationScoped
public class Invitations {
  /** The unexpired invitations the token can claim, with the inviting business's name. */
  public List<Results.OpenInvitation> open(Requests.TokenEmail token) {
    throw new UnsupportedOperationException();
  }
}
