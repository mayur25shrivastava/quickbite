import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { MemoryRouter } from 'react-router-dom';
import App from '../App';
import { AuthProvider } from '../auth/AuthContext';
import { CartProvider } from '../cart/CartContext';
import type { MenuItem, OrderView } from '../api/types';
import { API, server } from './server';

export const USER = { id: 'u-1', email: 'asha@example.com', roles: ['CUSTOMER'], createdAt: '2026-01-01T00:00:00Z' };

/** Pretends the user logged in earlier: tokens in storage and a working /api/auth/me. */
export function signedIn(): void {
  localStorage.setItem(
    'quickbite.tokens',
    JSON.stringify({ accessToken: 'access-1', refreshToken: 'refresh-1', tokenType: 'Bearer', expiresInSeconds: 900 }),
  );
  server.use(http.get(`${API}/api/auth/me`, () => HttpResponse.json(USER)));
}

export function cartWith(restaurantId: string, restaurantName: string, lines: { itemId: string; name: string; unitPrice: number; qty: number }[]): void {
  localStorage.setItem('quickbite.cart', JSON.stringify({ restaurantId, restaurantName, lines }));
}

/** The whole app (routes, providers) at a given URL. Retries are off so failures show up at once. */
export function renderApp(route = '/') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <CartProvider>
          <MemoryRouter initialEntries={[route]}>
            <App />
          </MemoryRouter>
        </CartProvider>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

export function menuItem(overrides: Partial<MenuItem> = {}): MenuItem {
  return {
    id: 'item-1',
    restaurantId: 'r-1',
    name: 'Margherita',
    description: 'Tomato and basil',
    price: 249,
    category: 'pizza',
    available: true,
    ...overrides,
  };
}

export function orderView(overrides: Partial<OrderView> = {}): OrderView {
  return {
    orderId: 'o-1',
    status: 'CONFIRMED',
    restaurantId: 'r-1',
    restaurantName: 'Napoli Corner',
    items: [{ itemId: 'item-1', name: 'Margherita', qty: 2, unitPrice: 249 }],
    totalAmount: 498,
    currency: 'INR',
    deliveryAddress: '12 Lake Road',
    timeline: [
      { status: 'PENDING', at: '2026-01-01T10:00:00Z', reason: null },
      { status: 'CONFIRMED', at: '2026-01-01T10:00:05Z', reason: null },
    ],
    eta: '2026-01-01T10:30:00Z',
    createdAt: '2026-01-01T10:00:00Z',
    updatedAt: '2026-01-01T10:00:05Z',
    ...overrides,
  };
}

export function problem(status: number, detail: string, extra: Record<string, unknown> = {}) {
  return HttpResponse.json({ type: 'about:blank', title: 'Error', status, detail, ...extra }, {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  });
}
