import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { orderView, renderApp, signedIn } from '../test/render';
import { API, server } from '../test/server';

const page = <T,>(content: T[], totalPages = 1) => ({ content, page: 0, size: 10, totalElements: content.length, totalPages });

describe('restaurants', () => {
  it('lists restaurants and searches by name', async () => {
    const queries: (string | null)[] = [];
    server.use(http.get(`${API}/api/catalog/restaurants`, ({ request }) => {
      const q = new URL(request.url).searchParams.get('q');
      queries.push(q);
      return HttpResponse.json(page(q
        ? [{ id: 'r-2', name: 'Thai Garden', cuisine: 'thai', address: '2 Road', open: true, ratingAvg: null, ratingCount: 0 }]
        : [{ id: 'r-1', name: 'Napoli Corner', cuisine: 'italian', address: '1 Road', open: false, ratingAvg: null, ratingCount: 0 }]));
    }));
    renderApp('/');

    expect(await screen.findByText('Napoli Corner')).toBeInTheDocument();
    expect(screen.getByText('Closed')).toBeInTheDocument();

    await userEvent.type(screen.getByLabelText('Search restaurants'), 'thai');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));

    expect(await screen.findByText('Thai Garden')).toBeInTheDocument();
    expect(queries).toEqual([null, 'thai']);
  });

  it('shows an empty state', async () => {
    server.use(http.get(`${API}/api/catalog/restaurants`, () => HttpResponse.json(page([]))));
    renderApp('/');

    expect(await screen.findByText('No restaurants found.')).toBeInTheDocument();
  });
});

describe('orders list', () => {
  it('shows the customer their orders with status and total', async () => {
    signedIn();
    server.use(http.get(`${API}/api/orders`, () => HttpResponse.json(page([orderView({ status: 'DELIVERED' })]))));
    renderApp('/orders');

    const link = await screen.findByRole('link', { name: /Napoli Corner/ });
    expect(link).toHaveAttribute('href', '/orders/o-1');
    expect(link).toHaveTextContent('Delivered');
    expect(link).toHaveTextContent('498');
  });

  it('pages through the history', async () => {
    signedIn();
    const pages: (string | null)[] = [];
    server.use(http.get(`${API}/api/orders`, ({ request }) => {
      pages.push(new URL(request.url).searchParams.get('page'));
      return HttpResponse.json(page([orderView()], 2));
    }));
    renderApp('/orders');

    await userEvent.click(await screen.findByRole('button', { name: 'Next' }));

    expect(await screen.findByText('Page 2 of 2')).toBeInTheDocument();
    expect(pages).toEqual(['0', '1']);
  });
});

describe('notifications', () => {
  it('shows the notification history with a link to the order', async () => {
    signedIn();
    server.use(http.get(`${API}/api/notifications`, () => HttpResponse.json(page([
      { id: 'n-1', orderId: 'o-1', type: 'ORDER_CONFIRMED', channel: 'PUSH', title: 'Order confirmed', body: 'Your order #o-1 is confirmed.', status: 'SENT', createdAt: '2026-01-01T10:00:05Z' },
    ]))));
    renderApp('/notifications');

    expect(await screen.findByText('Order confirmed')).toBeInTheDocument();
    expect(screen.getByText('Push')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View order' })).toHaveAttribute('href', '/orders/o-1');
  });

  it('explains an empty history', async () => {
    signedIn();
    server.use(http.get(`${API}/api/notifications`, () => HttpResponse.json(page([]))));
    renderApp('/notifications');

    expect(await screen.findByText(/Nothing here yet/)).toBeInTheDocument();
  });
});
