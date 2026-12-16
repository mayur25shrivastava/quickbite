import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { problem, renderApp, USER } from '../test/render';
import { API, server } from '../test/server';

const tokens = { accessToken: 'access-1', refreshToken: 'refresh-1', tokenType: 'Bearer', expiresInSeconds: 900 };

function fakeRestaurants() {
  server.use(http.get(`${API}/api/catalog/restaurants`, () =>
    HttpResponse.json({ content: [], page: 0, size: 12, totalElements: 0, totalPages: 0 })));
}

describe('sign in and sign up', () => {
  it('signs in, stores the tokens and goes back to the restaurants', async () => {
    fakeRestaurants();
    server.use(
      http.post(`${API}/api/auth/login`, async ({ request }) => {
        expect(await request.json()).toEqual({ email: 'asha@example.com', password: 'Password123' });
        return HttpResponse.json(tokens);
      }),
      http.get(`${API}/api/auth/me`, () => HttpResponse.json(USER)),
    );
    renderApp('/login');

    await userEvent.type(screen.getByLabelText('Email'), 'asha@example.com');
    await userEvent.type(screen.getByLabelText('Password'), 'Password123');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('heading', { name: 'Restaurants' })).toBeInTheDocument();
    expect(screen.getByText('asha@example.com')).toBeInTheDocument();
    expect(JSON.parse(localStorage.getItem('quickbite.tokens') ?? '{}').accessToken).toBe('access-1');
  });

  it('shows the server message for a wrong password and stays on the page', async () => {
    server.use(http.post(`${API}/api/auth/login`, () => problem(401, 'Invalid email or password')));
    renderApp('/login');

    await userEvent.type(screen.getByLabelText('Email'), 'asha@example.com');
    await userEvent.type(screen.getByLabelText('Password'), 'wrong-password');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password');
    expect(localStorage.getItem('quickbite.tokens')).toBeNull();
  });

  it('registers and then signs in', async () => {
    fakeRestaurants();
    const calls: string[] = [];
    server.use(
      http.post(`${API}/api/auth/register`, () => {
        calls.push('register');
        return HttpResponse.json(USER, { status: 201 });
      }),
      http.post(`${API}/api/auth/login`, () => {
        calls.push('login');
        return HttpResponse.json(tokens);
      }),
      http.get(`${API}/api/auth/me`, () => HttpResponse.json(USER)),
    );
    renderApp('/register');

    await userEvent.type(screen.getByLabelText('Email'), 'asha@example.com');
    await userEvent.type(screen.getByLabelText('Password'), 'Password123');
    await userEvent.click(screen.getByRole('button', { name: 'Create your account' }));

    expect(await screen.findByRole('heading', { name: 'Restaurants' })).toBeInTheDocument();
    expect(calls).toEqual(['register', 'login']);
  });

  it('sends a signed-out visitor from a private page to the login page', async () => {
    renderApp('/orders');

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('a stored session is checked on load; an invalid one is dropped', async () => {
    localStorage.setItem('quickbite.tokens', JSON.stringify(tokens));
    server.use(
      http.get(`${API}/api/auth/me`, () => problem(401, 'expired')),
      http.post(`${API}/api/auth/refresh`, () => problem(401, 'refresh token expired')),
    );
    renderApp('/orders');

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(localStorage.getItem('quickbite.tokens')).toBeNull();
  });
});
