package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.PaymentRecords;

/**
 * Plan PI8, T3 (abuse case A15): a file or a statement is never passed off as a BIR invoice or
 * receipt (ADR 0019, ADR 0021 PD2). No header, no component of the statement's records and no
 * source of the report classes says invoice, receipt, official, TIN or VAT.
 */
class ReportWordingTest {
  private static final Path BASE = Path.of("src/main/java/ph/com/ridgewell/county");

  /** The words in any case, and TIN and VAT as the abbreviations they are. */
  private static final Pattern FORBIDDEN =
      Pattern.compile("(?i:invoice|receipt|official)|\\bTIN\\b|\\bVAT\\b");

  private static final List<String> SOURCES =
      List.of(
          "domain/Csv.java",
          "domain/Period.java",
          "domain/ReportRows.java",
          "persistence/Reports.java",
          "persistence/Statements.java",
          "api/Periods.java",
          "api/ReportCsv.java",
          "api/ReportViews.java",
          "api/OwnerReportResource.java",
          "domain/PaymentRecords.java",
          "domain/PaymentRules.java",
          "persistence/Payment.java",
          "persistence/PaymentAllocation.java",
          "persistence/PaymentCredit.java",
          "persistence/PaymentLists.java",
          "persistence/PaymentReplays.java",
          "persistence/PaymentSplits.java",
          "persistence/PaymentVoid.java",
          "persistence/Payments.java",
          "persistence/Receivables.java",
          "api/OwnerPaymentResource.java",
          "api/PaymentInputs.java",
          "api/PaymentViews.java",
          // PI17, but for paymongo/PayMongoClient, which has to write names of PayMongo's own.
          "domain/OnlineRecords.java",
          "domain/OnlineRules.java",
          "domain/Secret.java",
          "persistence/OnlineArrivals.java",
          "persistence/OnlineCheckStore.java",
          "persistence/OnlineCheckout.java",
          "persistence/OnlineChecks.java",
          "persistence/OnlineConnections.java",
          "persistence/OnlineConnectionStore.java",
          "persistence/OnlineEvents.java",
          "persistence/OnlineLog.java",
          "persistence/OnlineOffers.java",
          "persistence/OnlineSessionStore.java",
          "persistence/PaymentConnection.java",
          "persistence/PaymentSession.java",
          "persistence/PublicAddress.java",
          "persistence/SecretBox.java",
          "persistence/SecretResealing.java",
          "persistence/SecretRotation.java",
          "persistence/Tokens.java",
          "api/OnlineInputs.java",
          "api/OnlineViews.java",
          "api/OwnerOnlinePaymentResource.java",
          "api/PaymentWebhookResource.java",
          "api/ResellerPaymentResource.java",
          "api/SecretDeserializer.java",
          // PI19
          "domain/NotificationLetters.java",
          "domain/NotificationRecords.java",
          "domain/NotificationRules.java",
          "mail/MailFailure.java",
          "persistence/DispatchLog.java",
          "persistence/DispatchTimer.java",
          "persistence/EmailDelivery.java",
          "persistence/EmailFanOut.java",
          "persistence/EmailOutbox.java",
          "persistence/EmailRound.java",
          "persistence/Notices.java",
          "persistence/Notification.java",
          "persistence/NotificationLists.java",
          "persistence/NotificationMarks.java",
          "persistence/NotificationRead.java",
          "persistence/NotificationSetting.java",
          "persistence/NotificationSettings.java",
          "api/NotificationInputs.java",
          "api/NotificationViews.java",
          "api/OwnerNotificationResource.java",
          "domain/SmsDue.java",
          "domain/SmsRecords.java",
          "domain/SmsRules.java",
          "domain/SmsText.java",
          "persistence/ResellerTexts.java",
          "persistence/SmsConnection.java",
          "persistence/SmsConnectionStore.java",
          "persistence/SmsConnections.java",
          "persistence/SmsLists.java",
          "persistence/SmsMessage.java",
          "persistence/SmsOutbox.java",
          "persistence/SmsQueue.java",
          "persistence/SmsResealing.java",
          "persistence/SmsRound.java",
          "api/OwnerSmsResource.java",
          "api/SmsInputs.java",
          "api/SmsViews.java",
          "mail/Mailbox.java",
          "outbound/BoundedBody.java",
          "paymongo/PayMongoJson.java",
          "paymongo/PayMongoSignature.java",
          "paymongo/ProviderFailure.java",
          "semaphore/SemaphoreClient.java",
          "semaphore/SemaphoreFailure.java");

  /** Plan PI17, B-X2, and PI19, 3.7: a new one cannot be left out without a word. */
  @Test
  void everySourceOfOnlinePaymentsAndOfTextsIsAmongThemButTheOneThatWritesPayMongosNames()
      throws IOException {
    List<String> missing = new ArrayList<>();
    try (var files = Files.walk(BASE)) {
      for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
        String source = BASE.relativize(file).toString().replace('\\', '/');
        if (source.matches(
                "(paymongo|semaphore)/.*|.*/[A-Za-z]*(Online|Payment|Secret|Sms)[A-Za-z]*\\.java")
            && !SOURCES.contains(source)) missing.add(source);
      }
    }
    assertEquals(List.of("paymongo/PayMongoClient.java"), missing);
  }

  @Test
  void noHeaderOfTheFourFilesSaysInvoiceReceiptOfficialTinOrVat() {
    List<String> found = new ArrayList<>();
    for (var header :
        List.of(
            ReportCsv.ORDERS,
            ReportCsv.SALES_BY_RESELLER,
            ReportCsv.SALES_BY_PRODUCT,
            ReportCsv.SALES_BY_DATE))
      for (String name : header) if (FORBIDDEN.matcher(name).find()) found.add(name);
    assertEquals(List.of(), found);
  }

  @Test
  void noComponentOfTheStatementSaysInvoiceReceiptOfficialTinOrVat() {
    List<String> found = new ArrayList<>();
    for (Class<?> record :
        List.of(
            PaymentRecords.Statement.class,
            PaymentRecords.StatementOrder.class,
            PaymentViews.Statement.class,
            PaymentViews.StatementOrder.class))
      for (String name :
          Arrays.stream(record.getRecordComponents()).map(RecordComponent::getName).toList())
        if (FORBIDDEN.matcher(name).find()) found.add(record.getName() + "." + name);
    assertEquals(List.of(), found);
  }

  @Test
  void noSourceOfTheReportClassesSaysInvoiceReceiptOfficialTinOrVat() throws IOException {
    List<String> found = new ArrayList<>();
    for (String source : SOURCES) {
      Path file = BASE.resolve(source);
      assertTrue(Files.exists(file), source + " does not exist");
      List<String> lines = Files.readAllLines(file);
      for (int i = 0; i < lines.size(); i++)
        if (FORBIDDEN.matcher(lines.get(i)).find())
          found.add(source + ":" + (i + 1) + ": " + lines.get(i).strip());
    }
    assertEquals(List.of(), found);
  }

  // Plan PI16, A-X3 (T21)
  @Test
  void noComponentOfAPaymentSaysInvoiceReceiptOfficialTinOrVatAndNoPaymentHasANumber() {
    List<String> found = new ArrayList<>();
    for (Class<?> records : List.of(PaymentViews.class, PaymentRecords.class))
      for (Class<?> record : records.getDeclaredClasses())
        for (RecordComponent component : record.getRecordComponents())
          if (FORBIDDEN.matcher(component.getName()).find())
            found.add(record.getName() + "." + component.getName());
    for (Class<?> payment :
        List.of(
            PaymentViews.Payment.class,
            PaymentViews.StatementPayment.class,
            PaymentRecords.Payment.class,
            PaymentRecords.StatementPayment.class))
      for (RecordComponent component : payment.getRecordComponents())
        if (component.getName().toLowerCase(java.util.Locale.ROOT).contains("number"))
          found.add(payment.getName() + "." + component.getName());
    assertEquals(List.of(), found);
  }
}
