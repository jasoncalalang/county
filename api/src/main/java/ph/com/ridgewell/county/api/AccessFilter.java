package ph.com.ridgewell.county.api;

import java.lang.reflect.Method;
import ph.com.ridgewell.county.domain.Access;

/** Checks the declared {@link Requires} level of every operation before its body is read. */
final class AccessFilter {
  private AccessFilter() {}

  /** The level a method declares, or {@link Access#OWNER}: an undeclared operation is owner only. */
  static Access levelOf(Method method) {
    throw new UnsupportedOperationException();
  }
}
