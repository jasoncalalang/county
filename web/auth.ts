// Wholesaler sign-in with Google through Auth.js (ADR 0002), mounted at /auth (ADR 0010).
// The dashboard calls the API from the browser with the Google ID token as a bearer token, so
// the session carries the ID token and refreshes it before Google's one-hour expiry.
import NextAuth from "next-auth";
import Google from "next-auth/providers/google";
import { nextToken, sessionTokens, tokenAtSignIn, type Refreshed } from "./lib/auth/refresh";

async function refreshIdToken(refreshToken: string) {
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      client_id: process.env.AUTH_GOOGLE_ID ?? "",
      client_secret: process.env.AUTH_GOOGLE_SECRET ?? "",
      grant_type: "refresh_token",
      refresh_token: refreshToken,
    }),
    cache: "no-store",
  });
  if (!response.ok) throw new Error(`Google token refresh failed: ${response.status}`);
  return (await response.json()) as Refreshed;
}

export const { handlers, auth, signIn, signOut } = NextAuth({
  basePath: "/auth",
  trustHost: true,
  session: { strategy: "jwt" },
  pages: { signIn: "/", error: "/" },
  providers: [
    Google({
      // offline + consent so Google returns a refresh token on every sign-in, not only the first.
      authorization: { params: { access_type: "offline", prompt: "consent", scope: "openid email profile" } },
    }),
  ],
  callbacks: {
    async jwt({ token, account }) {
      if (account) {
        return tokenAtSignIn(token, account);
      }
      return nextToken(token, new Date(), refreshIdToken);
    },
    session({ session, token }) {
      return { ...session, ...sessionTokens(token) };
    },
  },
});
