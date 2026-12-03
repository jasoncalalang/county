package ph.com.ridgewell.county.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import ph.com.ridgewell.county.domain.Access;

/**
 * The least a caller must be to call this operation. {@link AccessFilter} is the only reader. It
 * goes on every resource method of an {@code @Authenticated} class, never on the class, and an
 * operation without it is owner only.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Requires {
  Access value();
}
