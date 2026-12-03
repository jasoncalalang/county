package ph.com.ridgewell.county.api;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.ext.Provider;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Access;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.persistence.Tenants;

/**
 * Checks the declared {@link Requires} level of every operation before its body is read. It is the
 * only reader of {@code @Requires} and the only place the API answers 403. It leaves a resource
 * that is not {@code @Authenticated} alone (a reseller's link) and an anonymous caller to
 * {@code @Authenticated}. The membership is read from the database on every request.
 */
@Provider
public class AccessFilter implements ContainerRequestFilter {
  @Context ResourceInfo resource;
  @Inject SecurityIdentity identity;
  @Inject Tenants tenants;

  @Override
  public void filter(ContainerRequestContext request) {
    if (!resource.getResourceClass().isAnnotationPresent(Authenticated.class)) return;
    if (identity.isAnonymous()) return;
    Access level = levelOf(resource.getResourceMethod());
    if (level == Access.SIGNED_IN) return;
    var role = tenants.member(Subjects.of(identity)).map(Caller::role);
    switch (level.verdict(role)) {
      case ALLOWED -> {}
      case NOT_A_MEMBER -> request.abortWith(Problem.response(404, "Not found", Map.of()));
      case OWNER_ONLY ->
          request.abortWith(Problem.response(403, "Only the owner can do this", Map.of()));
    }
  }

  /** The level a method declares, or {@link Access#OWNER}: an undeclared operation is owner only. */
  static Access levelOf(Method method) {
    return Optional.ofNullable(method.getAnnotation(Requires.class))
        .map(Requires::value)
        .orElse(Access.OWNER);
  }
}
