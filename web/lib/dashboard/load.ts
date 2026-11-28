export interface LoadState<T> {
  /** The latest data, or null until the first response. It stays while a reload is in flight. */
  data: T | null;
  /** What the latest failed request threw; cleared by the next success. */
  error: unknown;
  loading: boolean;
  /** The id of the newest request; answers to older ones are ignored. */
  latest: number;
  /** Failed requests since the last success. */
  failures: number;
  /** When the last success arrived, in milliseconds since the epoch. */
  loadedAt: number | null;
}

export type LoadAction<T> =
  | { type: "start"; request: number }
  | { type: "loaded"; request: number; data: T; at: number }
  | { type: "failed"; request: number; error: unknown }
  | { type: "edit"; edit: (data: T | null) => T | null };

export function initialLoad<T>(): LoadState<T> {
  return { data: null, error: null, loading: false, latest: 0, failures: 0, loadedAt: null };
}

export function loadReducer<T>(state: LoadState<T>, action: LoadAction<T>): LoadState<T> {
  switch (action.type) {
    case "start":
      return { ...state, loading: true, latest: action.request };
    case "loaded":
      if (action.request !== state.latest) return state;
      return { ...state, data: action.data, error: null, loading: false, failures: 0, loadedAt: action.at };
    case "failed":
      if (action.request !== state.latest) return state;
      return { ...state, error: action.error, loading: false, failures: state.failures + 1 };
    case "edit":
      return { ...state, data: action.edit(state.data) };
  }
}

export interface LoadRun<T> {
  /** This request's id; the hook hands out ids in order. */
  request: number;
  /** The id of the newest request so far. */
  newest: () => number;
  fetch: () => Promise<T>;
  dispatch: (action: LoadAction<T>) => void;
  onError?: (error: unknown) => void;
  now: () => number;
}

/** One request of a load. A failure is reported to `onError` only while it is the newest request. */
export async function performLoad<T>({ request, newest, fetch, dispatch, onError, now }: LoadRun<T>): Promise<void> {
  dispatch({ type: "start", request });
  try {
    dispatch({ type: "loaded", request, data: await fetch(), at: now() });
  } catch (error) {
    dispatch({ type: "failed", request, error });
    if (request === newest()) onError?.(error);
  }
}
