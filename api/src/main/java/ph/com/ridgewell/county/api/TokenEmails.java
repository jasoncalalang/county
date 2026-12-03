package ph.com.ridgewell.county.api;

import io.quarkus.security.identity.SecurityIdentity;
import org.eclipse.microprofile.jwt.JsonWebToken;
import ph.com.ridgewell.county.domain.Requests;

/**
 * The email claims of the request's verified ID token, as the token carries them. This is the one
 * use of a token's email: matching a staff invitation, once (ADR 0022). The email stored on
 * {@code app_user} is a description and is never used to match.
 */
final class TokenEmails {
  private TokenEmails() {}

  static Requests.TokenEmail of(SecurityIdentity identity) {
    if (!(identity.getPrincipal() instanceof JsonWebToken jwt))
      return new Requests.TokenEmail(null, null, null);
    return new Requests.TokenEmail(
        text(jwt.getClaim("email")), jwt.getClaim("email_verified"), text(jwt.getClaim("hd")));
  }

  /** The claim if it is text; any other JSON type is no claim. */
  private static String text(Object claim) {
    return claim instanceof String text ? text : null;
  }
}
