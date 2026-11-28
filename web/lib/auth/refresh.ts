export const REFRESH_MARGIN_SECONDS = 0;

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

export async function nextToken<T extends TokenState>(token: T, now: Date, refresh: RefreshCall): Promise<T> {
  void now;
  void refresh;
  return token;
}

export function tokenAtSignIn<T extends TokenState>(
  token: T,
  account: { id_token?: string; refresh_token?: string; expires_at?: number },
): T {
  void account;
  return token;
}

export function sessionTokens(token: TokenState): { idToken?: string; idTokenExpiresAt?: number; error?: TokenState["error"] } {
  void token;
  return {};
}
