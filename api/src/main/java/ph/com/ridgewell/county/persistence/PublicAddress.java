package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Where the deployment is reached from outside: the one place its address is read. */
@ApplicationScoped
public class PublicAddress {
  @ConfigProperty(name = "county.public-url")
  String site;

  /** The address of a path, which starts with a slash. */
  String of(String path) {
    return site.replaceAll("/$", "") + path;
  }
}
