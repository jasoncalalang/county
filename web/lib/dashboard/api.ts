"use client";
// The dashboard's calls to the API: from the browser, at the relative URL /api, with the Google
// ID token as the bearer token (ADR 0010). One retry after refreshing the session on a 401;
// if that fails too, back to the sign-in screen with "Please sign in again" (UI design, 8).
import { getSession, signOut, useSession } from "next-auth/react";
import { useCallback, useMemo } from "react";
import type { Problem } from "../api-types";

export class ApiError extends Error {
  constructor(readonly problem: Problem) {
    super(problem.detail ?? problem.title ?? `HTTP ${problem.status}`);
  }
  get status() {
    return this.problem.status;
  }
  /** Field messages keyed by JSON path, e.g. `{ mobile: "Enter a Philippine mobile number" }`. */
  get fields(): Record<string, string> {
    return this.problem.errors ?? {};
  }
}

/** The API's message for one field of a failed request, if it named that field. */
export function fieldError(error: unknown, field: string): string | undefined {
  return error instanceof ApiError ? error.fields[field] : undefined;
}

export type Method = "GET" | "POST" | "PUT" | "DELETE";

export async function request(
  token: string | undefined,
  method: Method,
  path: string,
  body?: unknown,
  accept = "application/json",
): Promise<Response> {
  return fetch(`/api${path}`, {
    method,
    cache: "no-store",
    headers: {
      accept,
      ...(token ? { authorization: `Bearer ${token}` } : {}),
      ...(body === undefined ? {} : { "content-type": "application/json" }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

async function parse<T>(response: Response): Promise<T> {
  const body = await response.json().catch(() => ({}));
  if (!response.ok) throw new ApiError({ status: response.status, ...body });
  return body as T;
}

/** What `callApi` needs from the outside world, so the retry runs without a browser. */
export interface Transport {
  request: (token: string | undefined, method: Method, path: string, body?: unknown, accept?: string) => Promise<Response>;
  getSession: () => Promise<{ idToken?: string; error?: string } | null>;
  signOut: (options: { redirectTo: string }) => Promise<unknown>;
}

export async function callApi<T>(
  transport: Transport,
  token: string | undefined,
  method: Method,
  path: string,
  body?: unknown,
): Promise<T> {
  let response = await transport.request(token, method, path, body);
  if (response.status === 401) {
    const fresh = await transport.getSession();
    // One retry, and only with a token other than the one just refused.
    if (fresh?.idToken && !fresh.error && fresh.idToken !== token) response = await transport.request(fresh.idToken, method, path, body);
    if (response.status === 401) {
      await transport.signOut({ redirectTo: "/?reason=expired" });
      throw new ApiError({ status: 401, detail: "Please sign in again" });
    }
  }
  return parse<T>(response);
}

/**
 * The request with the one retry after a 401, answering the response itself: for an answer that
 * is not JSON, such as a downloaded file. A second 401 signs out and rejects.
 */
export async function sendApi(
  transport: Transport,
  token: string | undefined,
  method: Method,
  path: string,
  body?: unknown,
  accept?: string,
): Promise<Response> {
  let response = await transport.request(token, method, path, body, accept);
  if (response.status === 401) {
    const fresh = await transport.getSession();
    // One retry, and only with a token other than the one just refused.
    if (fresh?.idToken && !fresh.error && fresh.idToken !== token) response = await transport.request(fresh.idToken, method, path, body, accept);
    if (response.status === 401) {
      await transport.signOut({ redirectTo: "/?reason=expired" });
      throw new ApiError({ status: 401, detail: "Please sign in again" });
    }
  }
  return response;
}

/** What the verbs call through: `callApi` with the transport and the token already chosen. */
export type Call = <T>(method: Method, path: string, body?: unknown) => Promise<T>;

export interface Verbs {
  get: <T>(path: string) => Promise<T>;
  post: <T>(path: string, body?: unknown) => Promise<T>;
  put: <T>(path: string, body: unknown) => Promise<T>;
  delete: <T>(path: string) => Promise<T>;
}

export function apiVerbs(call: Call): Verbs {
  return {
    get: (path) => call("GET", path),
    post: (path, body) => call("POST", path, body),
    put: (path, body) => call("PUT", path, body),
    delete: (path) => call("DELETE", path),
  };
}

const transport: Transport = { request, getSession, signOut };

export function useApi() {
  const { data } = useSession();
  const token = data?.idToken;

  const call = useCallback(
    <T,>(method: Method, path: string, body?: unknown): Promise<T> => callApi<T>(transport, token, method, path, body),
    [token],
  );

  return useMemo(() => ({ ready: Boolean(token), ...apiVerbs(call) }), [call, token]);
}

export type Api = ReturnType<typeof useApi>;
