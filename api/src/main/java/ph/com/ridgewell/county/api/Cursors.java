package ph.com.ridgewell.county.api;

import java.util.Optional;
import ph.com.ridgewell.county.domain.Paging;

/** The cursor of each list: a position in the list's order, as base64url text. */
final class Cursors {
  private Cursors() {}

  static final class Codec<K> {
    String encode(K key) {
      throw new UnsupportedOperationException();
    }

    Optional<K> decode(String text) {
      throw new UnsupportedOperationException();
    }
  }

  static final Codec<Paging.ProductKey> PRODUCTS = new Codec<>();
  static final Codec<Paging.ResellerKey> RESELLERS = new Codec<>();
}
