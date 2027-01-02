package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/** The streams that are open on this pod (ADR 0029). */
@ApplicationScoped
public class LiveStreams {
  /** This business was written to. */
  public void changed(long tenantId) {
    throw new UnsupportedOperationException();
  }

  /** Any business may have been: nobody listened for a while. */
  public void changedAll() {
    throw new UnsupportedOperationException();
  }
}
