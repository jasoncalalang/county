package ph.com.ridgewell.county.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What a staff invitation is: the form of its address, who may claim it and how long it lasts
 * (ADR 0022). The address is plain ASCII, trimmed and lower-cased and nothing else: dots and plus
 * tags are kept, because a rule for one provider that is wrong for another is a takeover.
 */
public final class InvitationRules {
  public static final Duration LIFETIME = Duration.ofDays(7);

  /** The most staff and open invitations, together, one business can have. */
  public static final int MAX_PEOPLE = 50;

  private static final int MAX_LENGTH = 254;
  private static final Pattern FORM =
      Pattern.compile("[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+");
  private static final String GMAIL = "@gmail.com";

  private InvitationRules() {}

  /**
   * The address as stored and matched, or nothing when it is not a plain ASCII address. The form is
   * checked before the case is folded, so a letter that folds to an ASCII one (the Kelvin sign)
   * is refused rather than turned into one.
   */
  public static Optional<String> canonical(String text) {
    if (text == null) return Optional.empty();
    String trimmed = text.strip();
    if (trimmed.length() > MAX_LENGTH || !FORM.matcher(trimmed).matches()) return Optional.empty();
    return Optional.of(lowerAscii(trimmed));
  }

  /**
   * Lower-cases the letters A to Z and nothing else, as PostgreSQL's {@code lower} does for ASCII.
   * It is not {@code String.toLowerCase}, which is the domain's one enum-to-text conversion (see
   * {@link Wire}) and folds characters beyond ASCII.
   */
  private static String lowerAscii(String ascii) {
    var folded = new StringBuilder(ascii.length());
    for (char c : ascii.toCharArray()) folded.append(c >= 'A' && c <= 'Z' ? (char) (c + 32) : c);
    return folded.toString();
  }

  /**
   * The canonical address this token may claim an invitation for, or nothing. The token's {@code
   * email_verified} must be the JSON value true, and Google must be authoritative for the address:
   * it is a {@code gmail.com} address, or the token names a Workspace domain ({@code hd}).
   */
  public static Optional<String> claimable(Requests.TokenEmail token) {
    if (!Boolean.TRUE.equals(token.emailVerified())) return Optional.empty();
    boolean workspace = token.hostedDomain() != null && !token.hostedDomain().isBlank();
    return canonical(token.email()).filter(address -> workspace || address.endsWith(GMAIL));
  }

  /** Whether an invitation that expires at {@code expiresAt} is expired at {@code now}. */
  public static boolean expired(Instant expiresAt, Instant now) {
    return !now.isBefore(expiresAt);
  }
}
