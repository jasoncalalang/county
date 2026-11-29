package ph.com.ridgewell.county.domain;

import java.util.Locale;
import java.util.Optional;

/**
 * A status or actor enum as the columns and the API spell it: its lowercase name. This is the one
 * place an enum becomes that text.
 */
public interface Wire {
  String name();

  default String wire() {
    return name().toLowerCase(Locale.ROOT);
  }

  /** The constant a stored or wire text names: the inverse of {@link #wire()}. */
  static <E extends Enum<E> & Wire> E parse(Class<E> type, String wire) {
    return Enum.valueOf(type, wire.toUpperCase(Locale.ROOT));
  }

  /**
   * The constant whose {@link #wire()} text is exactly {@code wire}: no other case, no padding.
   * This is how user input becomes a constant; {@link #parse} is for stored text.
   */
  static <E extends Enum<E> & Wire> Optional<E> exact(Class<E> type, String wire) {
    for (E constant : type.getEnumConstants()) {
      if (constant.wire().equals(wire)) return Optional.of(constant);
    }
    return Optional.empty();
  }
}
