import { describe, expect, it, vi } from "vitest";
import { nextToken, REFRESH_MARGIN_SECONDS, sessionTokens, tokenAtSignIn, type RefreshCall, type TokenState } from "./refresh";

// The Google ID token the dashboard sends to the API expires after an hour. These tests decide
// when the session refreshes it, and what leaves the server. Tokens are obviously fake strings.

const NOW = new Date("2027-03-01T08:00:00.750Z");
const NOW_SECONDS = Math.floor(NOW.getTime() / 1000);

const signedIn = (expiresAt: number | undefined): TokenState & { sub: string; email: string } => ({
  sub: "google-subject-1",
  email: "owner@example.test",
  idToken: "fake-id-old",
  refreshToken: "fake-refresh-old",
  expiresAt,
});

function google(answer: Awaited<ReturnType<RefreshCall>> | Error) {
  return vi.fn<RefreshCall>(async () => {
    if (answer instanceof Error) throw answer;
    return answer;
  });
}

describe("REFRESH_MARGIN_SECONDS", () => {
  it("is two minutes before expiry", () => {
    expect(REFRESH_MARGIN_SECONDS).toBe(120);
  });
});

describe("nextToken", () => {
  describe("when the token is not yet due", () => {
    it("returns it as it is, without asking Google", async () => {
      const token = signedIn(NOW_SECONDS + 3000);
      const refresh = google({ id_token: "fake-id-new", expires_in: 3599 });
      expect(await nextToken(token, NOW, refresh)).toBe(token);
      expect(refresh).not.toHaveBeenCalled();
    });

    it("waits until 120 seconds before expiry, decided from the now it is given", async () => {
      const refresh = google({ id_token: "fake-id-new", expires_in: 3599 });
      const justOutside = signedIn(NOW_SECONDS + REFRESH_MARGIN_SECONDS + 1);
      expect(await nextToken(justOutside, NOW, refresh)).toBe(justOutside);
      expect(refresh).not.toHaveBeenCalled();

      await nextToken(signedIn(NOW_SECONDS + REFRESH_MARGIN_SECONDS), NOW, refresh);
      expect(refresh).toHaveBeenCalledTimes(1);
    });
  });

  describe("when the token is due", () => {
    it("refreshes inside the margin and returns the new ID token and expiry", async () => {
      const refresh = google({ id_token: "fake-id-new", expires_in: 3599, refresh_token: "fake-refresh-new" });
      const result = await nextToken(signedIn(NOW_SECONDS + 60), NOW, refresh);
      expect(refresh).toHaveBeenCalledWith("fake-refresh-old");
      expect(result).toEqual({
        sub: "google-subject-1",
        email: "owner@example.test",
        idToken: "fake-id-new",
        refreshToken: "fake-refresh-new",
        expiresAt: NOW_SECONDS + 3599,
        error: undefined,
      });
    });

    it("refreshes a token that has already expired", async () => {
      const refresh = google({ id_token: "fake-id-new", expires_in: 3599 });
      const result = await nextToken(signedIn(NOW_SECONDS - 5000), NOW, refresh);
      expect(result.idToken).toBe("fake-id-new");
      expect(result.expiresAt).toBe(NOW_SECONDS + 3599);
    });

    it("refreshes a token that has no expiry", async () => {
      const refresh = google({ id_token: "fake-id-new", expires_in: 3599 });
      const result = await nextToken(signedIn(undefined), NOW, refresh);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(result.expiresAt).toBe(NOW_SECONDS + 3599);
    });

    it("keeps the old refresh token when Google sends no new one", async () => {
      const refresh = google({ id_token: "fake-id-new", expires_in: 3599 });
      const result = await nextToken(signedIn(NOW_SECONDS), NOW, refresh);
      expect(result.refreshToken).toBe("fake-refresh-old");
    });

    it("keeps the old ID token when Google sends no new one", async () => {
      const refresh = google({ expires_in: 3599 });
      const result = await nextToken(signedIn(NOW_SECONDS), NOW, refresh);
      expect(result.idToken).toBe("fake-id-old");
      expect(result.expiresAt).toBe(NOW_SECONDS + 3599);
    });

    it("clears an earlier error once Google answers", async () => {
      const refresh = google({ id_token: "fake-id-new", expires_in: 3599 });
      const result = await nextToken({ ...signedIn(NOW_SECONDS), error: "RefreshTokenError" as const }, NOW, refresh);
      expect(result.error).toBeUndefined();
    });

    it("does not change the token it was given", async () => {
      const token = signedIn(NOW_SECONDS);
      const copy = structuredClone(token);
      await nextToken(token, NOW, google({ id_token: "fake-id-new", expires_in: 3599 }));
      expect(token).toEqual(copy);
    });
  });

  describe("when it cannot refresh", () => {
    it("marks a token with no refresh token, without asking Google", async () => {
      const refresh = google({ id_token: "fake-id-new", expires_in: 3599 });
      const token = { ...signedIn(NOW_SECONDS - 1), refreshToken: undefined };
      const result = await nextToken(token, NOW, refresh);
      expect(result).toEqual({ ...token, error: "RefreshTokenMissing" });
      expect(refresh).not.toHaveBeenCalled();
    });

    it("marks the token when Google refuses, and keeps what it had", async () => {
      const token = signedIn(NOW_SECONDS - 1);
      const result = await nextToken(token, NOW, google(new Error("Google token refresh failed: 400")));
      expect(result).toEqual({ ...token, error: "RefreshTokenError" });
    });

    it("puts no text from the failure into the result", async () => {
      const secret = "fake-secret-in-the-error-text";
      const result = await nextToken(signedIn(NOW_SECONDS - 1), NOW, google(new Error(`refused ${secret}`)));
      expect(JSON.stringify(result)).not.toContain(secret);
      expect(result.error).toBe("RefreshTokenError");
    });

    it("never logs a token", async () => {
      const spies = (["log", "info", "warn", "error", "debug"] as const).map((level) => vi.spyOn(console, level));
      await nextToken(signedIn(NOW_SECONDS - 1), NOW, google(new Error("refused")));
      await nextToken({ ...signedIn(NOW_SECONDS - 1), refreshToken: undefined }, NOW, google({ expires_in: 1 }));
      for (const spy of spies) expect(spy).not.toHaveBeenCalled();
      vi.restoreAllMocks();
    });
  });
});

describe("tokenAtSignIn", () => {
  it("takes the ID token, refresh token and expiry from Google's account, and clears any error", () => {
    const token = { sub: "google-subject-1", error: "RefreshTokenError" as const };
    const account = { id_token: "fake-id-signin", refresh_token: "fake-refresh-signin", expires_at: NOW_SECONDS + 3599 };
    expect(tokenAtSignIn(token, account)).toEqual({
      sub: "google-subject-1",
      idToken: "fake-id-signin",
      refreshToken: "fake-refresh-signin",
      expiresAt: NOW_SECONDS + 3599,
      error: undefined,
    });
  });
});

describe("sessionTokens", () => {
  it("exposes the ID token, its expiry and the error, and nothing else", () => {
    const token = { ...signedIn(NOW_SECONDS + 3000), error: "RefreshTokenError" as const };
    const exposed = sessionTokens(token);
    expect(exposed).toEqual({ idToken: "fake-id-old", idTokenExpiresAt: NOW_SECONDS + 3000, error: "RefreshTokenError" });
    expect(Object.keys(exposed).sort()).toEqual(["error", "idToken", "idTokenExpiresAt"]);
  });

  it("never carries the refresh token", () => {
    const exposed = sessionTokens(signedIn(NOW_SECONDS));
    expect(JSON.stringify(exposed)).not.toContain("fake-refresh-old");
    expect(exposed).not.toHaveProperty("refreshToken");
  });
});
