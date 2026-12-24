package ph.com.ridgewell.county.api;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A line with exactly one of {@code sellingUnitId} and {@code productId}. Neither and both are
 * refused on {@code sellingUnitId}, the form that stays.
 */
@Documented
@Constraint(validatedBy = NamesOneItem.Validator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface NamesOneItem {
  String message() default "Name one item";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  class Validator implements ConstraintValidator<NamesOneItem, Inputs.Line> {
    @Override
    public boolean isValid(Inputs.Line line, ConstraintValidatorContext context) {
      if (line == null || (line.sellingUnitId() == null) != (line.productId() == null)) return true;
      context.disableDefaultConstraintViolation();
      context
          .buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
          .addPropertyNode("sellingUnitId")
          .addConstraintViolation();
      return false;
    }
  }
}
