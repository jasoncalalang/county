package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.hibernate.SessionFactory;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.junit.jupiter.api.Test;

/**
 * ADR 0009 and 0013: Flyway owns the schema, and Hibernate validates it when the API starts, so an
 * entity and a migration that part company stop the pod instead of failing a request.
 */
@QuarkusTest
class SchemaValidationTest {
  @Inject AgroalDataSource source;
  @Inject SessionFactory sessions;

  @ConfigProperty(name = "quarkus.hibernate-orm.schema-management.strategy")
  String strategy;

  @Test
  void theApiValidatesTheSchemaWhenItStarts() {
    assertEquals("validate", strategy);
  }

  @Test
  void theMigratedSchemaMatchesEveryEntity() {
    assertDoesNotThrow(() -> sessions.getSchemaManager().validateMappedObjects());
  }

  /** Plan PI11, M4 and PI12, M4: the tables of stock are mapped, so the check above covers them. */
  @Test
  void stockIsMappedAndSoValidated() {
    var mapped =
        sessions.getMetamodel().getEntities().stream().map(entity -> entity.getName()).toList();
    for (String entity : java.util.List.of("StockLevel", "StockLot", "StockMovement"))
      assertTrue(mapped.contains(entity), entity + " is not mapped");
  }

  /** Plan PI13, A6: the tables of recipes are mapped, so the check above covers them. */
  @Test
  void recipesAreMappedAndSoValidated() {
    var mapped =
        sessions.getMetamodel().getEntities().stream().map(entity -> entity.getName()).toList();
    for (String entity : java.util.List.of("Recipe", "RecipeLine"))
      assertTrue(mapped.contains(entity), entity + " is not mapped");
  }

  /** Plan PI13, B4: the tables of production runs are mapped, so the check above covers them. */
  @Test
  void productionRunsAreMappedAndSoValidated() {
    var mapped =
        sessions.getMetamodel().getEntities().stream().map(entity -> entity.getName()).toList();
    for (String entity : java.util.List.of("ProductionRun", "ProductionRunLine"))
      assertTrue(mapped.contains(entity), entity + " is not mapped");
  }

  /** Plan PI14, M3 and M6: the tables of purchasing are mapped, so the check above covers them. */
  @Test
  void purchasingIsMappedAndSoValidated() {
    var mapped =
        sessions.getMetamodel().getEntities().stream().map(entity -> entity.getName()).toList();
    for (String entity :
        java.util.List.of(
            "Supplier", "PurchaseOrder", "PurchaseOrderLine",
            "PurchaseReceipt", "PurchaseReceiptLine"))
      assertTrue(mapped.contains(entity), entity + " is not mapped");
  }

  /** Plan PI15, A-M3: the table of branches is mapped, so the check above covers it. */
  @Test
  void branchesAreMappedAndSoValidated() {
    var mapped =
        sessions.getMetamodel().getEntities().stream().map(entity -> entity.getName()).toList();
    assertTrue(mapped.contains("Branch"), "Branch is not mapped");
  }

  /** Plan PI15, C-M1: the table of transfers is mapped, so the check above covers it. */
  @Test
  void transfersAreMappedAndSoValidated() {
    var mapped =
        sessions.getMetamodel().getEntities().stream().map(entity -> entity.getName()).toList();
    assertTrue(mapped.contains("StockTransfer"), "StockTransfer is not mapped");
  }

  /** Plan PI16, A-M1: the tables of payments are mapped, so the check above covers them. */
  @Test
  void paymentsAreMappedAndSoValidated() {
    var mapped =
        sessions.getMetamodel().getEntities().stream().map(entity -> entity.getName()).toList();
    for (String entity : java.util.List.of("Payment", "PaymentAllocation", "PaymentVoid"))
      assertTrue(mapped.contains(entity), entity + " is not mapped");
  }

  /** Plan PI16, C-M1: the key of a use of credit is mapped, so the check above covers it. */
  @Test
  void theKeyOfAUseOfCreditIsMappedAndSoValidated() {
    var line = sessions.getMetamodel().entity("ph.com.ridgewell.county.persistence.PaymentAllocation");
    assertTrue(
        line.getAttributes().stream().anyMatch(a -> a.getName().equals("creditKey")),
        "PaymentAllocation has no creditKey");
  }

  /** Plan PI17, A-M1 and B-M1: both tables are mapped, so the check above covers them. */
  @Test
  void onlinePaymentsAreMappedAndSoValidated() {
    var mapped =
        sessions.getMetamodel().getEntities().stream().map(entity -> entity.getName()).toList();
    for (String entity : java.util.List.of("PaymentConnection", "PaymentSession"))
      assertTrue(mapped.contains(entity), entity + " is not mapped");
  }

  @Test
  void aColumnMissingFromTheRunSchemaIsRefused() throws Exception {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "ALTER TABLE app_user RENAME COLUMN display_name TO display_name_drift");
      try {
        var refusal =
            assertThrows(
                SchemaManagementException.class,
                () -> sessions.getSchemaManager().validateMappedObjects());
        assertTrue(refusal.getMessage().contains("display_name"), refusal.getMessage());
      } finally {
        TestSql.execute(c, "ALTER TABLE app_user RENAME COLUMN display_name_drift TO display_name");
      }
    }
    assertDoesNotThrow(() -> sessions.getSchemaManager().validateMappedObjects());
  }
}
