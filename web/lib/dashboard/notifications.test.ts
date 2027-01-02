import { describe, expect, it, vi } from "vitest";
import { ApiError } from "./api";
import { readUnread } from "./notifications";

const answering = (body: unknown) => vi.fn().mockResolvedValue(body);
const refusing = (error: unknown) => vi.fn().mockRejectedValue(error);

describe("readUnread", () => {
  it("is the API's number", async () => {
    const get = answering({ unread: 4 });
    expect(await readUnread(get)).toBe(4);
    expect(get).toHaveBeenCalledWith("/notifications/count");
    expect(await readUnread(answering({ unread: 0 }))).toBe(0);
  });

  it("is null for an API of before notifications, and for a body that was cut off", async () => {
    expect(await readUnread(refusing(new ApiError({ status: 404 })))).toBeNull();
    expect(await readUnread(answering({}))).toBeNull();
    expect(await readUnread(answering({ unread: "4" }))).toBeNull();
  });

  it("throws any other failure, so that the link keeps the number it had", async () => {
    await expect(readUnread(refusing(new ApiError({ status: 500 })))).rejects.toBeInstanceOf(ApiError);
    await expect(readUnread(refusing(new TypeError("network")))).rejects.toThrow("network");
  });
});
