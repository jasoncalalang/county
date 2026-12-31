package ph.com.ridgewell.county;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.persistence.Column;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.persistence.Branch;

/**
 * What is per branch says so (plan PI15): an entity of such a table maps its branch as a number
 * that cannot be left out, so that a row written without one is refused and not filled in.
 */
class BranchStructureTest {
  /** The entities whose rows are at a branch. */
  private static final List<String> MAPPED =
      List.of(
          "CutoffOverride",
          "DeliveryBlackout",
          "ProductionRun",
          "PurchaseOrder",
          "Reseller",
          "SalesOrder",
          "StockLevel",
          "StockMovement");

  @Test
  void whatIsAtABranchMapsItAsANumberThatIsNeverNull() throws ClassNotFoundException {
    List<String> without = new ArrayList<>();
    for (String entity : MAPPED) {
      var type = Class.forName(Branch.class.getPackageName() + "." + entity);
      boolean maps =
          Arrays.stream(type.getFields())
              .anyMatch(
                  field ->
                      field.getName().equals("branchId")
                          && field.getType() == long.class
                          && field.isAnnotationPresent(Column.class)
                          && field.getAnnotation(Column.class).name().equals("branch_id"));
      if (!maps) without.add(entity);
    }
    assertEquals(List.of(), without);
  }
}
