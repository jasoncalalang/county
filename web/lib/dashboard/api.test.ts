import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError, apiVerbs, callApi, type Call, type Method, type Transport } from "./api";

// The dashboard's call to the API: one retry after a 401 with a refreshed session, then back to
// the sign-in screen. Tokens here are obviously fake strings.

const OLD = "fake-token-old";
const FRESH = "fake-token-fresh";

function json(status: number, body?: unknown): Response {
  return new Response(body === undefined ? null : JSON.stringify(body), { status });
}

interface Sent {
  token: string | undefined;
  method: Method;
  path: string;
  body: unknown;
}

/** A transport that answers with `responses` in turn and records what it was asked. */
function transport(responses: (Response | Error)[], session: Awaited<ReturnType<Transport["getSession"]>> = { idToken: FRESH }) {
  const sent: Sent[] = [];
  const calls = { getSession: 0, signOut: [] as { redirectTo: string }[] };
  const fake: Transport = {
    request: async (token, method, path, body) => {
      sent.push({ token, method, path, body });
      const next = responses[sent.length - 1];
      if (!next) throw new Error("unexpected extra request");
      if (next instanceof Error) throw next;
      return next;
    },
    getSession: async () => {
      calls.getSession += 1;
      return session;
    },
    signOut: async (options) => {
      calls.signOut.push(options);
    },
  };
  return { fake, sent, calls };
}

/** The error a call rejected with. */
async function rejection(call: Promise<unknown>): Promise<ApiError> {
  try {
    await call;
  } catch (error) {
    return error as ApiError;
  }
  return expect.unreachable("expected the call to reject");
}

afterEach(() => vi.restoreAllMocks());

describe("callApi", () => {
  it("returns the parsed body of a success after one request", async () => {
    const { fake, sent, calls } = transport([json(200, [{ id: 1 }])]);
    await expect(callApi(fake, OLD, "GET", "/products")).resolves.toEqual([{ id: 1 }]);
    expect(sent).toEqual([{ token: OLD, method: "GET", path: "/products", body: undefined }]);
    expect(calls.getSession).toBe(0);
    expect(calls.signOut).toEqual([]);
  });

  it("returns an empty object for a success with no body", async () => {
    const { fake } = transport([json(204)]);
    await expect(callApi(fake, OLD, "POST", "/resellers/1/block")).resolves.toEqual({});
  });

  describe("after a 401", () => {
    it("asks for a fresh session and tries once more with its token", async () => {
      const { fake, sent, calls } = transport([json(401), json(200, { id: 7 })]);
      await expect(callApi(fake, OLD, "GET", "/orders?date=2027-03-01")).resolves.toEqual({ id: 7 });
      expect(sent.map((s) => s.token)).toEqual([OLD, FRESH]);
      expect(sent.map((s) => s.path)).toEqual(["/orders?date=2027-03-01", "/orders?date=2027-03-01"]);
      expect(calls.getSession).toBe(1);
      expect(calls.signOut).toEqual([]);
    });

    it("sends the request body again, unchanged, with the same method", async () => {
      const body = { name: "Mila", mobile: "09171234567" };
      const { fake, sent } = transport([json(401), json(201, { id: 1 })]);
      await callApi(fake, OLD, "POST", "/resellers", body);
      expect(sent).toHaveLength(2);
      expect(sent[1].method).toBe("POST");
      expect(sent[1].body).toBe(body);
      expect(body).toEqual({ name: "Mila", mobile: "09171234567" });
    });

    it("signs out to the expired screen and throws when the retry is a 401 too", async () => {
      const { fake, sent, calls } = transport([json(401), json(401)]);
      const failure = await rejection(callApi(fake, OLD, "PUT", "/products/1", { price: 5 }));
      expect(failure).toBeInstanceOf(ApiError);
      expect(failure.status).toBe(401);
      expect(failure.message).toBe("Please sign in again");
      expect(calls.signOut).toEqual([{ redirectTo: "/?reason=expired" }]);
      expect(sent).toHaveLength(2);
    });

    it("never retries more than once", async () => {
      const { fake, sent } = transport([json(401), json(401), json(200, {})]);
      await callApi(fake, OLD, "GET", "/me").catch(() => undefined);
      expect(sent).toHaveLength(2);
    });

    it("signs out without a second request when the refreshed session carries an error", async () => {
      const { fake, sent, calls } = transport([json(401)], { idToken: FRESH, error: "RefreshTokenError" });
      await expect(callApi(fake, OLD, "GET", "/me")).rejects.toMatchObject({ status: 401 });
      expect(sent).toHaveLength(1);
      expect(calls.signOut).toEqual([{ redirectTo: "/?reason=expired" }]);
    });

    it("signs out without a second request when the refreshed session has no token", async () => {
      const none = transport([json(401)], {});
      await expect(callApi(none.fake, OLD, "GET", "/me")).rejects.toMatchObject({ status: 401 });
      expect(none.sent).toHaveLength(1);
      expect(none.calls.signOut).toHaveLength(1);

      const gone = transport([json(401)], null);
      await expect(callApi(gone.fake, OLD, "GET", "/me")).rejects.toMatchObject({ status: 401 });
      expect(gone.sent).toHaveLength(1);
      expect(gone.calls.signOut).toHaveLength(1);
    });

    it("throws the retry's own error, without signing out, when it fails another way", async () => {
      const { fake, calls } = transport([json(401), json(500, { title: "Server error" })]);
      await expect(callApi(fake, OLD, "GET", "/me")).rejects.toMatchObject({ status: 500, message: "Server error" });
      expect(calls.signOut).toEqual([]);
    });

    it("signs out without a second request when the session hands back the token that was refused", async () => {
      const { fake, sent, calls } = transport([json(401), json(200, { ok: true })], { idToken: OLD });
      const failure = await rejection(callApi(fake, OLD, "GET", "/me"));
      expect(failure.status).toBe(401);
      expect(failure.message).toBe("Please sign in again");
      expect(sent).toHaveLength(1);
      expect(calls.getSession).toBe(1);
      expect(calls.signOut).toEqual([{ redirectTo: "/?reason=expired" }]);
    });

    it("retries when the call had no token and the session now has one", async () => {
      const { fake, sent } = transport([json(401), json(200, { ok: true })], { idToken: FRESH });
      await expect(callApi(fake, undefined, "GET", "/me")).resolves.toEqual({ ok: true });
      expect(sent.map((s) => s.token)).toEqual([undefined, FRESH]);
    });

    it("never logs a token", async () => {
      const spies = (["log", "info", "warn", "error", "debug"] as const).map((level) => vi.spyOn(console, level));
      const { fake } = transport([json(401), json(401)]);
      await callApi(fake, OLD, "GET", "/me").catch(() => undefined);
      for (const spy of spies) expect(spy).not.toHaveBeenCalled();
    });
  });

  describe("any other failure", () => {
    it.each([400, 403, 404, 409, 422, 500])("is not retried when it is a %d", async (status) => {
      const { fake, sent, calls } = transport([json(status, { title: "Refused", errors: { name: "Bad" } })]);
      const failure = await rejection(callApi(fake, OLD, "POST", "/products", { name: "x" }));
      expect(failure).toBeInstanceOf(ApiError);
      expect(failure.status).toBe(status);
      expect(failure.fields).toEqual({ name: "Bad" });
      expect(sent).toHaveLength(1);
      expect(calls.getSession).toBe(0);
      expect(calls.signOut).toEqual([]);
    });

    it("carries the API's detail, then its title, then the status, as the message", async () => {
      const detail = transport([json(409, { title: "Conflict", detail: "Unit cannot change after ordering" })]);
      await expect(callApi(detail.fake, OLD, "PUT", "/products/1", {})).rejects.toThrow("Unit cannot change after ordering");
      const title = transport([json(409, { title: "Conflict" })]);
      await expect(callApi(title.fake, OLD, "PUT", "/products/1", {})).rejects.toThrow("Conflict");
      const bare = transport([new Response("<html>bad gateway</html>", { status: 502 })]);
      await expect(callApi(bare.fake, OLD, "GET", "/me")).rejects.toThrow("HTTP 502");
    });

    it("lets a network failure through without retrying", async () => {
      const { fake, sent, calls } = transport([new TypeError("fetch failed")]);
      await expect(callApi(fake, OLD, "GET", "/me")).rejects.toThrow("fetch failed");
      expect(sent).toHaveLength(1);
      expect(calls.getSession).toBe(0);
    });
  });
});

describe("apiVerbs", () => {
  /** A call that records what each verb asked for. */
  function recorder() {
    const asked: { method: Method; path: string; body: unknown; args: number }[] = [];
    const call: Call = async <T,>(...args: [Method, string, unknown?]) => {
      asked.push({ method: args[0], path: args[1], body: args[2], args: args.length });
      return { ok: true } as T;
    };
    return { call, asked };
  }

  it("delete calls DELETE on the path with no body", async () => {
    const { call, asked } = recorder();
    await expect(apiVerbs(call).delete("/products/3/tier-prices/7")).resolves.toEqual({ ok: true });
    expect(asked).toEqual([{ method: "DELETE", path: "/products/3/tier-prices/7", body: undefined, args: 2 }]);
  });

  it("get, post and put call as before", async () => {
    const { call, asked } = recorder();
    const verbs = apiVerbs(call);
    await verbs.get("/products");
    await verbs.post("/resellers", { name: "Mila" });
    await verbs.post("/resellers/1/block");
    await verbs.put("/products/1", { price: 5 });
    expect(asked).toEqual([
      { method: "GET", path: "/products", body: undefined, args: 2 },
      { method: "POST", path: "/resellers", body: { name: "Mila" }, args: 3 },
      { method: "POST", path: "/resellers/1/block", body: undefined, args: 3 },
      { method: "PUT", path: "/products/1", body: { price: 5 }, args: 3 },
    ]);
  });
});

describe("callApi with DELETE", () => {
  it("resolves a 204 with no body", async () => {
    const { fake, sent } = transport([json(204)]);
    await expect(callApi(fake, OLD, "DELETE", "/products/3/tier-prices/7")).resolves.toEqual({});
    expect(sent).toEqual([{ token: OLD, method: "DELETE", path: "/products/3/tier-prices/7", body: undefined }]);
  });

  it("retries a 401 once with the fresh token, as the same DELETE", async () => {
    const { fake, sent, calls } = transport([json(401), json(204)]);
    await expect(callApi(fake, OLD, "DELETE", "/products/3/tier-prices/7")).resolves.toEqual({});
    expect(sent.map((s) => [s.token, s.method, s.path])).toEqual([
      [OLD, "DELETE", "/products/3/tier-prices/7"],
      [FRESH, "DELETE", "/products/3/tier-prices/7"],
    ]);
    expect(calls.signOut).toEqual([]);
  });

  it("signs out when the retry is a 401 too", async () => {
    const { fake, sent, calls } = transport([json(401), json(401)]);
    await expect(callApi(fake, OLD, "DELETE", "/products/3/tier-prices/7")).rejects.toMatchObject({ status: 401 });
    expect(sent).toHaveLength(2);
    expect(calls.signOut).toEqual([{ redirectTo: "/?reason=expired" }]);
  });
});
