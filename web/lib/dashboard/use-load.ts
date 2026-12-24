"use client";
// One page load: fetch when the page can, keep the old data on screen while it reloads, and hand
// failures to the caller. The state transitions are loadReducer's; this only wires them to React.
import { useCallback, useEffect, useReducer, useRef } from "react";
import { initialLoad, loadReducer, performLoad } from "./load";

interface Options {
  /** False until the page can call the API (the session has a token). */
  enabled?: boolean;
  /** Called when the newest request fails, e.g. to show a toast. A superseded request stays silent. */
  onError?: (error: unknown) => void;
  /** Reload every this many milliseconds while the page is open. */
  pollMs?: number;
}

/** `fetch` must keep its identity between renders (useCallback): a new one starts a new load. */
export function useLoad<T>(fetch: () => Promise<T>, { enabled = true, onError, pollMs }: Options = {}) {
  const [state, dispatch] = useReducer(loadReducer<T>, undefined, initialLoad<T>);
  const requests = useRef(0);
  const failed = useRef(onError);
  useEffect(() => {
    failed.current = onError;
  });

  const load = useCallback(async () => {
    if (!enabled) return;
    requests.current += 1;
    await performLoad({
      request: requests.current,
      newest: () => requests.current,
      fetch,
      dispatch,
      onError: (error) => failed.current?.(error),
      now: Date.now,
    });
  }, [enabled, fetch]);

  useEffect(() => {
    load();
    if (!pollMs) return;
    const timer = setInterval(load, pollMs);
    return () => clearInterval(timer);
  }, [load, pollMs]);

  const latestLoad = useRef(load);
  useEffect(() => {
    latestLoad.current = load;
  });
  /** Load again what the page asks for by now, also when called from a render before the last one. */
  const reload = useCallback(() => latestLoad.current(), []);

  /** Change the data the page holds, e.g. after the owner saves a row. */
  const edit = useCallback((change: (data: T | null) => T | null) => dispatch({ type: "edit", edit: change }), []);
  const replace = useCallback((data: T) => dispatch({ type: "edit", edit: () => data }), []);

  return { ...state, reload, edit, replace };
}
