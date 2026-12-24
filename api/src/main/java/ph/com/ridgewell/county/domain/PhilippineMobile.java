package ph.com.ridgewell.county.domain;

/** Canonical mobile number stored for tenant-local uniqueness. */
public final class PhilippineMobile {
  private PhilippineMobile() {}

  public static String normalize(String value) {
    if (value == null || !value.matches("[+0-9 -]+")) {
      throw new IllegalArgumentException("Enter a Philippine mobile number");
    }
    String digits = value.replace(" ", "").replace("-", "");
    if (digits.matches("09[0-9]{9}")) return "+63" + digits.substring(1);
    if (digits.matches("9[0-9]{9}")) return "+63" + digits;
    if (digits.matches("639[0-9]{9}")) return "+" + digits;
    if (digits.matches("\\+639[0-9]{9}")) return digits;
    throw new IllegalArgumentException("Enter a Philippine mobile number");
  }

  /**
   * A stored number as the dashboard shows it, {@code 0917 123 4567}, which {@link #normalize}
   * reads back. Anything not in the stored form is written as it is.
   */
  public static String display(String stored) {
    if (!stored.matches("\\+639[0-9]{9}")) return stored;
    return "0" + stored.substring(3, 6) + " " + stored.substring(6, 9) + " " + stored.substring(9);
  }
}
