package ph.com.ridgewell.county.api;

import io.quarkus.security.identity.SecurityIdentity;
import org.eclipse.microprofile.jwt.JsonWebToken;
import ph.com.ridgewell.county.domain.Requests;

/**
 * The name and email claims of the request's verified ID token, as the token carries them. The
 * email is used to match a staff invitation, once (ADR 0022). The name and email that {@code GET
 * /me} and joining store on {@code app_user} are a description: they never decide who someone is or
 * who may join. Removing a staff member reads the stored email to withdraw that person's open
 * invitations, and a round of sending reads it to mail a member who asked for it (ADR 0028).
 */
final class TokenEmails {
  private TokenEmails() {}

  static Requests.TokenEmail of(SecurityIdentity identity) {
    if (!(identity.getPrincipal() instanceof JsonWebToken jwt))
      return new Requests.TokenEmail(null, null, null, null);
    return new Requests.TokenEmail(
        text(jwt.getClaim("email")),
        jwt.getClaim("email_verified"),
        text(jwt.getClaim("hd")),
        text(jwt.getClaim("name")));
  }

  /** The claim if it is text; any other JSON type is no claim. */
  private static String text(Object claim) {
    return claim instanceof String text ? text : null;
  }
}
