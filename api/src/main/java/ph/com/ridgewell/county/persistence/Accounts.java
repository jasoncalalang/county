package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/** Who the caller is: their user, their business and their role in it. */
@ApplicationScoped
public class Accounts {
  public Results.Me me(String subject, String displayName, String email) {
    throw new UnsupportedOperationException();
  }

  public Results.Business create(String subject, Requests.Settings input) {
    throw new UnsupportedOperationException();
  }
}
