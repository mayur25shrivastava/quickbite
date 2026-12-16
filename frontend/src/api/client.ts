import type { TokenResponse } from './types';

/** Base URL of the gateway. */
export const API_URL: string = (import.meta.env.VITE_API_URL ?? 'http://localhost:8080').replace(/\/+$/, '');

/** An error answer from the API (RFC 7807 problem JSON) or from the network. */
export class ApiError extends Error {
  readonly status: number;
  readonly fieldErrors: Record<string, string>;
  readonly correlationId?: string;

  constructor(status: number, message: string, fieldErrors: Record<string, string> = {}, correlationId?: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.fieldErrors = fieldErrors;
    this.correlationId = correlationId;
  }
}

/** Where the client gets and stores tokens. The auth module plugs itself in (keeps this file free of React). */
export interface TokenStore {
  get(): TokenResponse | null;
  set(tokens: TokenResponse | null): void;
}

let store: TokenStore = { get: () => null, set: () => undefined };
let refreshing: Promise<boolean> | null = null;

export function configureTokenStore(next: TokenStore): void {
  store = next;
}

export function currentAccessToken(): string | null {
  return store.get()?.accessToken ?? null;
}

/** Asks for new tokens with the refresh token. Several calls at the same time share ONE refresh request. */
export function refreshTokens(): Promise<boolean> {
  if (refreshing) {
    return refreshing;
  }
  const tokens = store.get();
  if (!tokens) {
    return Promise.resolve(false);
  }
  refreshing = (async () => {
    try {
      const response = await fetch(`${API_URL}/api/auth/refresh`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken: tokens.refreshToken }),
      });
      if (!response.ok) {
        store.set(null);
        return false;
      }
      store.set((await response.json()) as TokenResponse);
      return true;
    } catch {
      return false; // network problem: keep the old tokens, the user may be offline for a moment
    } finally {
      refreshing = null;
    }
  })();
  return refreshing;
}

/**
 * After a 401: true when it is worth repeating the call. If another call already replaced the token we used, no
 * refresh is needed (refreshing again would waste a request, and with rotating refresh tokens could even fail).
 */
async function tokenIsFresh(tokenUsed: string | null): Promise<boolean> {
  const current = currentAccessToken();
  if (current !== null && current !== tokenUsed) {
    return true;
  }
  return refreshTokens();
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE';
  body?: unknown;
  headers?: Record<string, string>;
  /** false for login/register/refresh: no token is sent and a 401 is a normal answer. */
  auth?: boolean;
}

async function toApiError(response: Response): Promise<ApiError> {
  let detail = '';
  let fieldErrors: Record<string, string> = {};
  let correlationId: string | undefined;
  try {
    const problem = await response.json();
    detail = typeof problem.detail === 'string' ? problem.detail : (problem.title ?? '');
    if (problem.errors && typeof problem.errors === 'object') {
      fieldErrors = problem.errors as Record<string, string>;
    }
    correlationId = problem.correlationId;
  } catch {
    // not JSON (for example a proxy error page): fall through to the generic text
  }
  return new ApiError(response.status, detail || `Request failed (${response.status})`, fieldErrors, correlationId);
}

/**
 * Calls the gateway and returns the parsed JSON (or undefined for 204). On 401 it refreshes the tokens once and
 * repeats the request. Problem answers become {@link ApiError}.
 */
export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', body, headers = {}, auth = true } = options;

  let tokenUsed: string | null = null;

  const send = (): Promise<Response> => {
    const finalHeaders: Record<string, string> = { Accept: 'application/json', ...headers };
    if (body !== undefined) {
      finalHeaders['Content-Type'] = 'application/json';
    }
    const token = auth ? currentAccessToken() : null;
    tokenUsed = token;
    if (token) {
      finalHeaders.Authorization = `Bearer ${token}`;
    }
    return fetch(`${API_URL}${path}`, {
      method,
      headers: finalHeaders,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  };

  let response: Response;
  try {
    response = await send();
    if (response.status === 401 && auth && (await tokenIsFresh(tokenUsed))) {
      response = await send();
    }
  } catch {
    throw new ApiError(0, 'Cannot reach the server. Check your connection and try again.');
  }

  if (!response.ok) {
    throw await toApiError(response);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}
