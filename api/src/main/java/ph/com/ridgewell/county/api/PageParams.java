package ph.com.ridgewell.county.api;

import jakarta.ws.rs.core.UriInfo;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Paging;

/** The paging parameters of a list request, read from the raw query. */
final class PageParams {
  private PageParams() {}

  static <K> Paging.Request<K> read(UriInfo uri, Cursors.Codec<K> codec) {
    var query = uri.getQueryParameters();
    int limit =
        Optional.ofNullable(query.getFirst("limit")).map(Integer::parseInt).orElse(Paging.DEFAULT_LIMIT);
    Optional<K> after =
        Optional.ofNullable(query.getFirst("after")).map(text -> codec.decode(text).orElseThrow());
    return new Paging.Request<>(limit, after);
  }
}
