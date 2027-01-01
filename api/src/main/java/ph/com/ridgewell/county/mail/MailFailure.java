package ph.com.ridgewell.county.mail;

/**
 * The mail server did not take an email, or nobody knows whether it did. It says nothing else: no
 * cause and no word of the server's, which could repeat the address.
 */
public final class MailFailure extends RuntimeException {
  public MailFailure() {
    super("The mail server did not take an email");
  }
}
