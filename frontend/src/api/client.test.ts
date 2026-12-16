import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { problem } from '../test/render';
import { API, server } from '../test/server';
import { ApiError, configureTokenStore, request, type TokenStore } from './client';
import type { TokenResponse } from './types';

let tokens: TokenResponse | null;
const store: TokenStore = { get: () => tokens, set: (next) => { tokens = next; } };
const tokenPair = (n: number): TokenResponse => ({ accessToken: `access-${n}`, refreshToken: `refresh-${n}`, tokenType: 'Bearer', expiresInSeconds: 900 });

/** Runs a call that must fail and returns its error. */
async function failure(call: Promise<unknown>): Promise<ApiError> {
  try {
    await call;
  } catch (e) {
    return e as ApiError;
  }
  throw new Error('expected the call to fail');
}

beforeEach(() => {
  tokens = tokenPair(1);
  configureTokenStore(store);
});

describe('request', () => {
  it('sends the access token and parses the JSON answer', async () => {
    let authorization: string | null = null;
    server.use(http.get(`${API}/api/thing`, ({ request: req }) => {
      authorization = req.headers.get('Authorization');
      return HttpResponse.json({ ok: true });
    }));

    await expect(request('/api/thing')).resolves.toEqual({ ok: true });
    expect(authorization).toBe('Bearer access-1');
  });

  it('sends no token for public calls', async () => {
    let authorization: string | null = 'unset';
    server.use(http.get(`${API}/api/public`, ({ request: req }) => {
      authorization = req.headers.get('Authorization');
      return HttpResponse.json([]);
    }));

    await request('/api/public', { auth: false });

    expect(authorization).toBeNull();
  });

  it('turns a problem answer into an ApiError with the detail and the field errors', async () => {
    server.use(http.post(`${API}/api/thing`, () =>
      problem(400, 'Validation failed', { errors: { deliveryAddress: 'must not be blank' }, correlationId: 'abc' })));

    const error = await failure(request('/api/thing', { method: 'POST', body: {} }));

    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(400);
    expect(error.message).toBe('Validation failed');
    expect(error.fieldErrors).toEqual({ deliveryAddress: 'must not be blank' });
    expect(error.correlationId).toBe('abc');
  });

  it('uses a generic message when the error body is not JSON', async () => {
    server.use(http.get(`${API}/api/thing`, () => new HttpResponse('<html>Bad gateway</html>', { status: 502 })));

    const error = await failure(request('/api/thing'));

    expect(error.status).toBe(502);
    expect(error.message).toBe('Request failed (502)');
  });

  it('reports a network failure as status 0', async () => {
    server.use(http.get(`${API}/api/thing`, () => HttpResponse.error()));

    const error = await failure(request('/api/thing'));

    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(0);
  });

  it('returns undefined for 204', async () => {
    server.use(http.get(`${API}/api/empty`, () => new HttpResponse(null, { status: 204 })));

    await expect(request('/api/empty')).resolves.toBeUndefined();
  });

  it('on 401 refreshes the tokens once and repeats the call with the new token', async () => {
    const seen: (string | null)[] = [];
    server.use(
      http.get(`${API}/api/thing`, ({ request: req }) => {
        seen.push(req.headers.get('Authorization'));
        return req.headers.get('Authorization') === 'Bearer access-2' ? HttpResponse.json({ ok: 1 }) : problem(401, 'expired');
      }),
      http.post(`${API}/api/auth/refresh`, async ({ request: req }) => {
        expect(await req.json()).toEqual({ refreshToken: 'refresh-1' });
        return HttpResponse.json(tokenPair(2));
      }),
    );

    await expect(request('/api/thing')).resolves.toEqual({ ok: 1 });
    expect(seen).toEqual(['Bearer access-1', 'Bearer access-2']);
    expect(tokens?.accessToken).toBe('access-2');
  });

  it('several calls that fail with 401 at the same time share ONE refresh', async () => {
    let refreshCalls = 0;
    server.use(
      http.get(`${API}/api/thing`, ({ request: req }) =>
        req.headers.get('Authorization') === 'Bearer access-2' ? HttpResponse.json({ ok: 1 }) : problem(401, 'expired')),
      http.post(`${API}/api/auth/refresh`, () => {
        refreshCalls++;
        return HttpResponse.json(tokenPair(2));
      }),
    );

    await Promise.all([request('/api/thing'), request('/api/thing'), request('/api/thing')]);

    expect(refreshCalls).toBe(1);
  });

  it('when the refresh token is rejected the session is cleared and the 401 is reported', async () => {
    server.use(
      http.get(`${API}/api/thing`, () => problem(401, 'expired')),
      http.post(`${API}/api/auth/refresh`, () => problem(401, 'refresh token expired')),
    );

    const error = await failure(request('/api/thing'));

    expect(error.status).toBe(401);
    expect(tokens).toBeNull();
  });

  it('does not try to refresh for calls without authentication (a wrong password is a normal 401)', async () => {
    let refreshCalls = 0;
    server.use(
      http.post(`${API}/api/auth/login`, () => problem(401, 'Invalid email or password')),
      http.post(`${API}/api/auth/refresh`, () => {
        refreshCalls++;
        return HttpResponse.json(tokenPair(2));
      }),
    );

    const error = await failure(request('/api/auth/login', { method: 'POST', body: {}, auth: false }));

    expect(error.message).toBe('Invalid email or password');
    expect(refreshCalls).toBe(0);
  });
});
