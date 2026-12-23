package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Caller;

/** Stub: the next commit writes the entries. */
@ApplicationScoped
public class AuditLog {
  public void record(
      Caller caller, Instant at, Audit.Action action, Audit.Target target, List<Audit.Change> changes) {
    throw new UnsupportedOperationException();
  }

  public void recordIfChanged(
      Caller caller, Instant at, Audit.Action action, Audit.Target target, List<Audit.Change> changes) {
    throw new UnsupportedOperationException();
  }
}
