import { describe, expect, test, vi } from "vitest";
import { ApiError } from "./api";
import { loadCounts } from "./counts";

// An older API has no count endpoints. The screens must show no numbers then, never zeros, and
// must not take a failed call for an older API.

describe("loadCounts", () => {
  test("asks for the path with its query and returns the answer", async () => {
    const get = vi.fn().mockResolvedValue({ placed: { count: 1, total: 2 } });
    expect(await loadCounts(get, "/orders/counts", { date: "2026-12-02", status: null })).toEqual({ placed: { count: 1, total: 2 } });
    expect(get).toHaveBeenCalledWith("/orders/counts?date=2026-12-02");
  });

  test("asks for the bare path with no query", async () => {
    const get = vi.fn().mockResolvedValue({});
    await loadCounts(get, "/quotes/counts");
    expect(get).toHaveBeenCalledWith("/quotes/counts");
  });

  test("a 404 is an older API: null, no numbers", async () => {
    const get = vi.fn().mockRejectedValue(new ApiError({ status: 404 }));
    expect(await loadCounts(get, "/orders/counts")).toBeNull();
  });

  test("any other failure is thrown, so the page can say it could not refresh", async () => {
    await expect(loadCounts(vi.fn().mockRejectedValue(new ApiError({ status: 500 })), "/orders/counts")).rejects.toBeInstanceOf(ApiError);
    await expect(loadCounts(vi.fn().mockRejectedValue(new TypeError("network")), "/orders/counts")).rejects.toThrow("network");
  });
});
