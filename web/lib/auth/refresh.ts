/** Refresh the Google ID token this long before it expires, so a request never carries a stale one. */
export const REFRESH_MARGIN_SECONDS = 120;

export interface TokenState {
  idToken?: string;
  refreshToken?: string;
  /** Seconds since the epoch. */
  expiresAt?: number;
  error?: "RefreshTokenMissing" | "RefreshTokenError";
}

/** What Google's token endpoint answers to a refresh. */
export interface Refreshed {
  id_token?: string;
  expires_in: number;
  refresh_token?: string;
}

export type RefreshCall = (refreshToken: string) => Promise<Refreshed>;

/**
 * The session token for the next request: the one it has while it is not due, otherwise a refresh
 * through `refresh`. A failure is recorded as an error code only; Google's answer stays out of it.
 */
export async function nextToken<T extends TokenState>(token: T, now: Date, refresh: RefreshCall): Promise<T> {
  const seconds = Math.floor(now.getTime() / 1000);
  if (token.expiresAt && seconds < token.expiresAt - REFRESH_MARGIN_SECONDS) return token;
  if (!token.refreshToken) return { ...token, error: "RefreshTokenMissing" };
  try {
    const fresh = await refresh(token.refreshToken);
    return {
      ...token,
      idToken: fresh.id_token ?? token.idToken,
      expiresAt: seconds + fresh.expires_in,
      refreshToken: fresh.refresh_token ?? token.refreshToken,
      error: undefined,
    };
  } catch {
    return { ...token, error: "RefreshTokenError" };
  }
}

/** The token at sign-in, from what Google returned for the account. */
export function tokenAtSignIn<T extends TokenState>(
  token: T,
  account: { id_token?: string; refresh_token?: string; expires_at?: number },
): T {
  return {
    ...token,
    idToken: account.id_token,
    refreshToken: account.refresh_token,
    expiresAt: account.expires_at,
    error: undefined,
  };
}

/** What the session shows the browser. The refresh token stays on the server. */
export function sessionTokens(token: TokenState): { idToken?: string; idTokenExpiresAt?: number; error?: TokenState["error"] } {
  return { idToken: token.idToken, idTokenExpiresAt: token.expiresAt, error: token.error };
}
