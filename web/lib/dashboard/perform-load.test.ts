import { describe, expect, it, vi } from "vitest";
import { performLoad, type LoadAction } from "./load";

// One request of a page load: dispatch start, then loaded or failed, and tell the caller about a
// failure only while the request is still the newest (threat J6).

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (error: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function run(options: { request?: number; newest?: number; fetch: () => Promise<string[]> }) {
  const actions: LoadAction<string[]>[] = [];
  const onError = vi.fn();
  const done = performLoad({
    request: options.request ?? 1,
    newest: () => options.newest ?? options.request ?? 1,
    fetch: options.fetch,
    dispatch: (action) => actions.push(action),
    onError,
    now: () => 4242,
  });
  return { actions, onError, done };
}

describe("performLoad", () => {
  it("dispatches start before it fetches, then loaded with the data and the time", async () => {
    const answer = deferred<string[]>();
    const { actions, done } = run({ request: 3, fetch: () => answer.promise });
    expect(actions).toEqual([{ type: "start", request: 3 }]);
    answer.resolve(["a"]);
    await done;
    expect(actions).toEqual([
      { type: "start", request: 3 },
      { type: "loaded", request: 3, data: ["a"], at: 4242 },
    ]);
  });

  it("does not call onError after a success", async () => {
    const { onError, done } = run({ fetch: async () => [] });
    await done;
    expect(onError).not.toHaveBeenCalled();
  });

  it("dispatches failed with the error and calls onError once when it is the newest request", async () => {
    const error = new Error("Could not load");
    const { actions, onError, done } = run({ request: 2, fetch: async () => Promise.reject(error) });
    await done;
    expect(actions).toEqual([
      { type: "start", request: 2 },
      { type: "failed", request: 2, error },
    ]);
    expect(onError).toHaveBeenCalledTimes(1);
    expect(onError).toHaveBeenCalledWith(error);
  });

  it("does not call onError for a failure from a request a newer one has replaced", async () => {
    const answer = deferred<string[]>();
    let newest = 1;
    const actions: LoadAction<string[]>[] = [];
    const onError = vi.fn();
    const done = performLoad({
      request: 1,
      newest: () => newest,
      fetch: () => answer.promise,
      dispatch: (action) => actions.push(action),
      onError,
      now: () => 1,
    });
    newest = 2;
    answer.reject(new Error("slow and late"));
    await done;
    expect(actions.at(-1)).toMatchObject({ type: "failed", request: 1 });
    expect(onError).not.toHaveBeenCalled();
  });

  it("still dispatches an older answer, for the reducer to ignore", async () => {
    const { actions, done } = run({ request: 1, newest: 2, fetch: async () => ["old"] });
    await done;
    expect(actions.at(-1)).toEqual({ type: "loaded", request: 1, data: ["old"], at: 4242 });
  });

  it("works without an onError", async () => {
    const actions: LoadAction<string[]>[] = [];
    await performLoad<string[]>({
      request: 1,
      newest: () => 1,
      fetch: async () => Promise.reject(new Error("x")),
      dispatch: (a) => actions.push(a),
      now: () => 1,
    });
    expect(actions.at(-1)).toMatchObject({ type: "failed" });
  });
});
