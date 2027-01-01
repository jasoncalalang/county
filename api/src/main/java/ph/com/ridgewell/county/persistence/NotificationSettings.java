package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/** Whether a member wants what happens by email (ADR 0028). */
@ApplicationScoped
public class NotificationSettings {
  /** The caller wants email, or no longer does. */
  public void set(String subject, boolean email) {
    throw new UnsupportedOperationException();
  }
}
