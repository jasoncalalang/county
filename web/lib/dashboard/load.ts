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
