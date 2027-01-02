package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import ph.com.ridgewell.county.domain.Results;

/** Whether a reseller is texted (ADR 0028, 17). */
@ApplicationScoped
public class ResellerTexts {
  public Results.Reseller start(String subject, long id) {
    throw new UnsupportedOperationException();
  }

  public Results.Reseller stop(String subject, long id) {
    throw new UnsupportedOperationException();
  }
}
