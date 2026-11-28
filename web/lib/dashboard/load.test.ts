import { describe, expect, it } from "vitest";
import { initialLoad, loadReducer, type LoadAction, type LoadState } from "./load";

// The state behind every dashboard page's load: loading, loaded, failed, reload, and a response
// from an older request arriving after a newer one (threat J6).

type List = { id: number }[];

function run(...actions: LoadAction<List>[]): LoadState<List> {
  return actions.reduce<LoadState<List>>((state, action) => loadReducer(Object.freeze({ ...state }), action), initialLoad<List>());
}

const start = (request: number): LoadAction<List> => ({ type: "start", request });
const loaded = (request: number, data: List, at = 1000): LoadAction<List> => ({ type: "loaded", request, data, at });
const failed = (request: number, error: unknown = new Error("Could not load")): LoadAction<List> => ({ type: "failed", request, error });

describe("loadReducer", () => {
  it("starts with nothing loaded, nothing loading and no failure", () => {
    expect(initialLoad<List>()).toEqual({ data: null, error: null, loading: false, latest: 0, failures: 0, loadedAt: null });
  });

  it("is loading, with no data yet, after the first start", () => {
    const state = run(start(1));
    expect(state.loading).toBe(true);
    expect(state.data).toBeNull();
    expect(state.latest).toBe(1);
  });

  it("holds the data and when it arrived once the request is answered", () => {
    const state = run(start(1), loaded(1, [{ id: 1 }], 5000));
    expect(state).toMatchObject({ data: [{ id: 1 }], loading: false, error: null, failures: 0, loadedAt: 5000 });
  });

  it("holds the failure, with its message, and no data when the first request fails", () => {
    const error = new Error("Could not load products, try again");
    const state = run(start(1), failed(1, error));
    expect(state.error).toBe(error);
    expect(state.loading).toBe(false);
    expect(state.data).toBeNull();
    expect(state.failures).toBe(1);
    expect(state.loadedAt).toBeNull();
  });

  describe("a reload", () => {
    it("keeps the old data visible while it is in flight", () => {
      const state = run(start(1), loaded(1, [{ id: 1 }]), start(2));
      expect(state.loading).toBe(true);
      expect(state.data).toEqual([{ id: 1 }]);
    });

    it("swaps in the new data when it arrives", () => {
      const state = run(start(1), loaded(1, [{ id: 1 }], 1000), start(2), loaded(2, [{ id: 2 }], 2000));
      expect(state).toMatchObject({ data: [{ id: 2 }], loading: false, loadedAt: 2000 });
    });

    it("keeps the old data, and counts the failure, when it fails", () => {
      const state = run(start(1), loaded(1, [{ id: 1 }], 1000), start(2), failed(2));
      expect(state).toMatchObject({ data: [{ id: 1 }], loading: false, failures: 1, loadedAt: 1000 });
      expect(state.error).toBeInstanceOf(Error);
    });

    it("counts failures in a row and starts again from zero after a success, which also clears the error", () => {
      const failing = run(start(1), failed(1), start(2), failed(2), start(3), failed(3));
      expect(failing.failures).toBe(3);
      const recovered = loadReducer(failing, loaded(3, [{ id: 3 }]));
      expect(recovered).toMatchObject({ failures: 0, error: null, data: [{ id: 3 }] });
    });
  });

  describe("an answer from an older request", () => {
    it("is ignored when a newer request has started", () => {
      const before = run(start(1), loaded(1, [{ id: 1 }]), start(2), start(3));
      const after = loadReducer(before, loaded(2, [{ id: 99 }]));
      expect(after).toBe(before);
      expect(after.data).toEqual([{ id: 1 }]);
      expect(after.loading).toBe(true);
    });

    it("is ignored when a newer request has already been answered", () => {
      const before = run(start(1), start(2), loaded(2, [{ id: 2 }], 2000));
      expect(loadReducer(before, loaded(1, [{ id: 1 }], 3000))).toBe(before);
    });

    it("does not count as a failure, nor stop the newer request loading", () => {
      const before = run(start(1), start(2));
      const after = loadReducer(before, failed(1));
      expect(after).toBe(before);
      expect(after.failures).toBe(0);
      expect(after.loading).toBe(true);
    });

    it("lets the newest request still land afterwards", () => {
      const state = run(start(1), start(2), loaded(1, [{ id: 1 }]), loaded(2, [{ id: 2 }]));
      expect(state.data).toEqual([{ id: 2 }]);
    });
  });

  describe("a local edit", () => {
    it("rewrites the data it is given and leaves the rest of the state alone", () => {
      const before = run(start(1), loaded(1, [{ id: 1 }, { id: 2 }], 4000));
      const after = loadReducer(before, { type: "edit", edit: (all) => all?.filter((x) => x.id !== 1) ?? all });
      expect(after).toEqual({ ...before, data: [{ id: 2 }] });
    });

    it("is handed null before the first response, and may leave it null", () => {
      const seen: (List | null)[] = [];
      const after = loadReducer(run(start(1)), {
        type: "edit",
        edit: (all) => {
          seen.push(all);
          return all;
        },
      });
      expect(seen).toEqual([null]);
      expect(after.data).toBeNull();
    });

    it("is replaced by a response that was already in flight", () => {
      const state = run(start(1), loaded(1, [{ id: 1 }]), start(2));
      const edited = loadReducer(state, { type: "edit", edit: () => [{ id: 7 }] });
      expect(loadReducer(edited, loaded(2, [{ id: 1 }, { id: 2 }])).data).toEqual([{ id: 1 }, { id: 2 }]);
    });
  });

  it("does not change the state it was given", () => {
    const before = Object.freeze(run(start(1)));
    expect(() => loadReducer(before, loaded(1, [{ id: 1 }]))).not.toThrow();
    expect(before.data).toBeNull();
    expect(before.loading).toBe(true);
  });
});
