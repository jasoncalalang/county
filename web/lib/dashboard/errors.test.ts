import { describe, expect, it } from "vitest";
import { ApiError } from "./api";
import { fieldErrors, hasStatus } from "./errors";

// Reading what the API refused with, in one place, so a page does not repeat
// `error instanceof ApiError && error.status === ...`.

describe("hasStatus", () => {
  it("is true for an API error with one of the statuses", () => {
    expect(hasStatus(new ApiError({ status: 409 }), 409)).toBe(true);
    expect(hasStatus(new ApiError({ status: 422 }), 404, 422)).toBe(true);
  });

  it("is false for an API error with another status", () => {
    expect(hasStatus(new ApiError({ status: 500 }), 409)).toBe(false);
    expect(hasStatus(new ApiError({ status: 401 }), 404, 422)).toBe(false);
  });

  it("is false for anything that is not an API error, even one that carries a status", () => {
    expect(hasStatus(Object.assign(new Error("x"), { status: 409 }), 409)).toBe(false);
    expect(hasStatus({ status: 409 }, 409)).toBe(false);
    expect(hasStatus(new TypeError("fetch failed"), 409)).toBe(false);
    expect(hasStatus(null, 409)).toBe(false);
    expect(hasStatus("409", 409)).toBe(false);
  });

  it("is false when no status is asked for", () => {
    expect(hasStatus(new ApiError({ status: 409 }))).toBe(false);
  });
});

describe("fieldErrors", () => {
  it("returns the messages the API gave, keyed by field", () => {
    const error = new ApiError({ status: 422, errors: { name: "Use 1 to 80 characters", price: "Enter a price" } });
    expect(fieldErrors(error)).toEqual({ name: "Use 1 to 80 characters", price: "Enter a price" });
  });

  it("is null when the API named no field", () => {
    expect(fieldErrors(new ApiError({ status: 409 }))).toBeNull();
    expect(fieldErrors(new ApiError({ status: 422, errors: {} }))).toBeNull();
  });

  it("is null for anything that is not an API error", () => {
    expect(fieldErrors(new Error("boom"))).toBeNull();
    expect(fieldErrors({ fields: { name: "x" } })).toBeNull();
    expect(fieldErrors(undefined)).toBeNull();
  });
});
