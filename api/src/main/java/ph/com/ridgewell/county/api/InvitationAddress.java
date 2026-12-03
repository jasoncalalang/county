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
import ph.com.ridgewell.county.domain.InvitationRules;

/**
 * An address a staff invitation can name: plain ASCII in the form {@link InvitationRules#canonical}
 * accepts. A null value is valid, as for every constraint here; {@code @NotBlank} refuses it. The
 * message never repeats what was sent.
 */
@Documented
@Constraint(validatedBy = InvitationAddress.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface InvitationAddress {
  String MESSAGE = "Enter an email address such as maria@gmail.com";

  String message() default MESSAGE;

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  class Validator implements ConstraintValidator<InvitationAddress, String> {
    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
      return value == null || InvitationRules.canonical(value).isPresent();
    }
  }
}
