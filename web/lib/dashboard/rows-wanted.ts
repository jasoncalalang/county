// How many rows a paged screen asks for: one page of 50 to begin with, 50 more for each "Load more",
// and one page again whenever the query changes. Kept apart from `useRows` so the decision is
// tested without a browser (a search after "Load more" once kept asking for the larger count).

export const PAGE_SIZE = 50;

/** The rows asked for, and the query (as `JSON.stringify` of it) they were asked for under. */
export interface RowsWanted {
  key: string;
  want: number;
}

/** What a screen asks for when it opens under `key`. */
export function firstPage(key: string): RowsWanted {
  return { key, want: PAGE_SIZE };
}

/** What to ask for under `key`: the same ask while the query is the same, one page when it differs. */
export function wantedFor(asked: RowsWanted, key: string): RowsWanted {
  return asked.key === key ? asked : firstPage(key);
}

/** What "Load more" asks for: the rows held and one page more. */
export function withMore(asked: RowsWanted): RowsWanted {
  return { key: asked.key, want: asked.want + PAGE_SIZE };
}
