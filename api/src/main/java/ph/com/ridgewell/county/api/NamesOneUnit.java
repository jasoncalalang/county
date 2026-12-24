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
 * A product body with exactly one of {@code unitId} and {@code unit}. Neither and both are refused
 * on {@code unitId}, the field a form shows.
 */
@Documented
@Constraint(validatedBy = NamesOneUnit.Validator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface NamesOneUnit {
  String message() default "Choose a unit";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  class Validator implements ConstraintValidator<NamesOneUnit, Inputs.Product> {
    @Override
    public boolean isValid(Inputs.Product product, ConstraintValidatorContext context) {
      if (product == null || (product.unitId() == null) != (product.unit() == null)) return true;
      context.disableDefaultConstraintViolation();
      context
          .buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
          .addPropertyNode("unitId")
          .addConstraintViolation();
      return false;
    }
  }
}
