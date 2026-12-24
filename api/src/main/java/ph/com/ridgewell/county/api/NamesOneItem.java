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
import ph.com.ridgewell.county.domain.Requests;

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

  /** A line of a request, by the two ways it may name its item. */
  interface Item {
    Long sellingUnitId();

    Long productId();

    /** What a line that passed the constraint names. */
    default Requests.LineItem item() {
      return sellingUnitId() == null
          ? new Requests.LineItem.BaseOf(productId())
          : new Requests.LineItem.OfSellingUnit(sellingUnitId());
    }
  }

  class Validator implements ConstraintValidator<NamesOneItem, Item> {
    @Override
    public boolean isValid(Item line, ConstraintValidatorContext context) {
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
