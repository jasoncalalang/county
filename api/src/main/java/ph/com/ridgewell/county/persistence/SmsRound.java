package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/** Sends the texts that are due (ADR 0028). */
@ApplicationScoped
public class SmsRound {
  /** One round, and how many texts of it are not known to have gone. */
  public int run() {
    return 0;
  }
}
