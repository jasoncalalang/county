package ph.com.ridgewell.county.mail;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** The deployment's way out for email (ADR 0028), which a deployment may be without. */
@ApplicationScoped
public class Mailbox {
  @ConfigProperty(name = "county.mail.from")
  Optional<String> from;

  /** Whether email was set up on this server. */
  public boolean available() {
    return from.isPresent();
  }
}
