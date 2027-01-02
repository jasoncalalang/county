package ph.com.ridgewell.county.api;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Wire;

/**
 * The cursor of each list: a position in the list's order, as unpadded base64url of a JSON array
 * (the list's tag, then the sort key of the last row sent). It holds no tenant, token or number
 * of the caller's, so a forged one can only move the caller within their own rows. A cursor is
 * checked on the way in: its length, its shape, its types and its bounds.
 */
final class Cursors {
  private Cursors() {}

  static final int MAX_LENGTH = 1024;

  private static final Pattern BASE64URL = Pattern.compile("[A-Za-z0-9_-]+");
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

  /** One list's cursor: its tag, how many key parts follow it, and how a key becomes parts. */
  static final class Codec<K> {
    private final String tag;
    private final int parts;
    private final Function<K, List<Object>> write;
    private final Function<List<JsonNode>, Optional<K>> read;

    private Codec(
        String tag,
        int parts,
        Function<K, List<Object>> write,
        Function<List<JsonNode>, Optional<K>> read) {
      this.tag = tag;
      this.parts = parts;
      this.write = write;
      this.read = read;
    }

    String encode(K key) {
      List<Object> array = new ArrayList<>();
      array.add(tag);
      array.addAll(write.apply(key));
      try {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(array));
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }

    /** A page of results as the page of views the API sends, with its key as a cursor. */
    <R, V> Views.Page<V> view(Results.Page<R, K> page, Function<R, V> row) {
      return new Views.Page<>(
          page.items().stream().map(row).toList(),
          page.nextCursor() == null ? null : encode(page.nextCursor()));
    }

    /** The key, or empty for anything this list's cursor cannot be. */
    Optional<K> decode(String text) {
      if (text.length() > MAX_LENGTH || !BASE64URL.matcher(text).matches()) return Optional.empty();
      try {
        var bytes = Base64.getUrlDecoder().decode(text);
        var json =
            UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
        var node = JSON.readTree(json);
        if (node == null
            || !node.isArray()
            || node.size() != parts + 1
            || !node.get(0).isTextual()
            || !node.get(0).textValue().equals(tag)) return Optional.empty();
        List<JsonNode> keyParts = new ArrayList<>();
        for (int i = 1; i < node.size(); i++) keyParts.add(node.get(i));
        return read.apply(keyParts);
      } catch (IllegalArgumentException | IOException e) {
        return Optional.empty();
      }
    }
  }

  private static Optional<Boolean> flag(JsonNode node) {
    return node.isBoolean() ? Optional.of(node.booleanValue()) : Optional.empty();
  }

  /** An id or a number: a whole number from 1 to the largest long. */
  private static Optional<Long> id(JsonNode node) {
    return node.isIntegralNumber() && node.canConvertToLong() && node.longValue() >= 1
        ? Optional.of(node.longValue())
        : Optional.empty();
  }

  /** Text without a NUL, which PostgreSQL refuses. */
  private static Optional<String> text(JsonNode node) {
    return node.isTextual() && node.textValue().indexOf('\0') < 0
        ? Optional.of(node.textValue())
        : Optional.empty();
  }

  /** A day as the API writes one. */
  private static Optional<LocalDate> day(JsonNode node) {
    return node.isTextual() ? DayDeserializer.day(node.textValue()) : Optional.empty();
  }

  static final Codec<Paging.ProductKey> PRODUCTS =
      new Codec<>(
          "p",
          2,
          key -> List.of(key.active(), key.id()),
          parts ->
              flag(parts.get(0))
                  .flatMap(active -> id(parts.get(1)).map(id -> new Paging.ProductKey(active, id))));

  static final Codec<Paging.ResellerKey> RESELLERS =
      new Codec<>(
          "r",
          2,
          key -> List.of(key.lowerName(), key.id()),
          parts ->
              text(parts.get(0))
                  .flatMap(
                      name -> id(parts.get(1)).map(id -> new Paging.ResellerKey(name, id))));

  /** An order status: exactly the text the API writes for one. */
  private static Optional<OrderRules.Status> orderStatus(JsonNode node) {
    return node.isTextual()
        ? Wire.exact(OrderRules.Status.class, node.textValue())
        : Optional.empty();
  }

  static final Codec<Paging.OrderKey> ORDERS =
      new Codec<>(
          "o",
          2,
          key -> List.of(key.status().wire(), key.number()),
          parts ->
              orderStatus(parts.get(0))
                  .flatMap(
                      status -> id(parts.get(1)).map(number -> new Paging.OrderKey(status, number))));

  static final Codec<Paging.QuoteKey> QUOTES =
      new Codec<>(
          "q", 1, key -> List.of(key.number()), parts -> id(parts.get(0)).map(Paging.QuoteKey::new));

  static final Codec<Paging.AuditKey> AUDIT =
      new Codec<>(
          "a", 1, key -> List.of(key.id()), parts -> id(parts.get(0)).map(Paging.AuditKey::new));

  static final Codec<Paging.StockKey> STOCK =
      new Codec<>(
          "s",
          3,
          key -> List.of(key.productId(), key.variantId(), key.branchId()),
          parts ->
              id(parts.get(0))
                  .flatMap(
                      product ->
                          id(parts.get(1))
                              .flatMap(
                                  variant ->
                                      id(parts.get(2))
                                          .map(
                                              branch ->
                                                  new Paging.StockKey(
                                                      product, variant, branch)))));

  static final Codec<Paging.MovementKey> MOVEMENTS =
      new Codec<>(
          "m",
          1,
          key -> List.of(key.id()),
          parts -> id(parts.get(0)).map(Paging.MovementKey::new));

  /** Two letters: the products have the first of them. */
  static final Codec<Paging.PurchaseKey> PURCHASE_ORDERS =
      new Codec<>(
          "po",
          1,
          key -> List.of(key.number()),
          parts -> id(parts.get(0)).map(Paging.PurchaseKey::new));

  static final Codec<Paging.ReceivingKey> RECEIVING =
      new Codec<>(
          "rcv",
          2,
          key ->
              Arrays.asList(
                  key.expectedOn() == null ? null : key.expectedOn().toString(), key.number()),
          parts ->
              id(parts.get(1))
                  .flatMap(
                      number ->
                          parts.get(0).isNull()
                              ? Optional.of(new Paging.ReceivingKey(null, number))
                              : day(parts.get(0))
                                  .map(day -> new Paging.ReceivingKey(day, number))));

  /** The resellers have this letter too, with one part more: neither is read as the other. */
  static final Codec<Paging.RunKey> RUNS =
      new Codec<>(
          "r",
          1,
          key -> List.of(key.id()),
          parts -> id(parts.get(0)).map(Paging.RunKey::new));

  static final Codec<Paging.TransferKey> TRANSFERS =
      new Codec<>(
          "t",
          1,
          key -> List.of(key.id()),
          parts -> id(parts.get(0)).map(Paging.TransferKey::new));

  /** Three letters: the products have the first of them. */
  static final Codec<Paging.PaymentKey> PAYMENTS =
      new Codec<>(
          "pay",
          1,
          key -> List.of(key.id()),
          parts -> id(parts.get(0)).map(Paging.PaymentKey::new));

  static final Codec<Paging.NotificationKey> NOTIFICATIONS =
      new Codec<>(
          "n",
          1,
          key -> List.of(key.id()),
          parts -> id(parts.get(0)).map(Paging.NotificationKey::new));

  static final Codec<Paging.SmsKey> SMS =
      new Codec<>(
          "t", 1, key -> List.of(key.id()), parts -> id(parts.get(0)).map(Paging.SmsKey::new));
}
