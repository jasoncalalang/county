package ph.com.ridgewell.county.domain;

import java.time.LocalTime;
import java.util.List;

/**
 * A place the business delivers from (ADR 0024): its cut-off, its delivery days, 1 Monday to 7
 * Sunday, whether it is open, and whether it is the one the business has from the start.
 */
public record BranchResult(
    long id,
    String name,
    LocalTime cutoff,
    List<Integer> deliveryDays,
    boolean active,
    boolean first) {}
