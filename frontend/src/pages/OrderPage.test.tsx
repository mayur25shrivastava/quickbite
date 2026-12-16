import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { orderView, renderApp, signedIn } from '../test/render';
import { API, server } from '../test/server';

/** A Server-Sent Events answer that sends the given events and then stays open (like the real stream). */
function sseResponse(events: { name: string; data: unknown }[], keepOpen = true): Response {
  const encoder = new TextEncoder();
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const event of events) {
        controller.enqueue(encoder.encode(`event: ${event.name}\ndata: ${JSON.stringify(event.data)}\n\n`));
      }
      if (!keepOpen) {
        controller.close();
      }
    },
  });
  return new HttpResponse(body, { headers: { 'Content-Type': 'text/event-stream' } });
}

const snapshot = {
  orderId: 'o-1', status: 'ASSIGNED', courierId: 'c-1', stage: 'TO_RESTAURANT', lat: 22.7, lng: 75.8, progress: 0.3,
  updatedAt: '2026-01-01T10:01:00Z',
};

describe('OrderPage', () => {
  it('shows status, items, total and the timeline', async () => {
    signedIn();
    server.use(http.get(`${API}/api/orders/o-1`, () => HttpResponse.json(orderView())));
    renderApp('/orders/o-1');

    expect(await screen.findByRole('heading', { name: 'Napoli Corner' })).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('Confirmed by the restaurant');
    expect(screen.getByText('2 × Margherita')).toBeInTheDocument();
    expect(screen.getByText('Delivering to 12 Lake Road')).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Timeline' })).toHaveTextContent('Placing your order');
    expect(screen.queryByRole('region', { name: 'Live tracking' })).not.toBeInTheDocument();
  });

  it('waits for a brand-new order that the read model does not know yet', async () => {
    signedIn();
    let calls = 0;
    server.use(http.get(`${API}/api/orders/o-1`, () => {
      calls++;
      return calls < 2 ? HttpResponse.json({ detail: 'Order not found' }, { status: 404 }) : HttpResponse.json(orderView());
    }));
    renderApp('/orders/o-1');

    expect(await screen.findByRole('heading', { name: 'Napoli Corner' }, { timeout: 4000 })).toBeInTheDocument();
    expect(calls).toBe(2);
  });

  it('lets the customer cancel a confirmed order', async () => {
    signedIn();
    let cancelled = false;
    server.use(
      http.get(`${API}/api/orders/o-1`, () => HttpResponse.json(orderView({ status: cancelled ? 'CANCELLED' : 'CONFIRMED' }))),
      http.post(`${API}/api/orders/o-1/cancel`, () => {
        cancelled = true;
        return HttpResponse.json({ id: 'o-1', status: 'CANCELLED' });
      }),
    );
    renderApp('/orders/o-1');

    await userEvent.click(await screen.findByRole('button', { name: 'Cancel order' }));

    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Cancelled'));
    expect(screen.queryByRole('button', { name: 'Cancel order' })).not.toBeInTheDocument();
  });

  it('offers no cancel button once a courier is on the way', async () => {
    signedIn();
    server.use(
      http.get(`${API}/api/orders/o-1`, () => HttpResponse.json(orderView({ status: 'PICKED_UP' }))),
      http.get(`${API}/api/tracking/orders/o-1/stream`, () => sseResponse([{ name: 'snapshot', data: { ...snapshot, status: 'PICKED_UP' } }])),
    );
    renderApp('/orders/o-1');

    await screen.findByRole('region', { name: 'Live tracking' });
    expect(screen.queryByRole('button', { name: 'Cancel order' })).not.toBeInTheDocument();
  });

  it('shows the live position from the stream and follows new events', async () => {
    signedIn();
    server.use(
      http.get(`${API}/api/orders/o-1`, () => HttpResponse.json(orderView({ status: 'ASSIGNED' }))),
      http.get(`${API}/api/tracking/orders/o-1/stream`, ({ request }) => {
        expect(request.headers.get('Authorization')).toBe('Bearer access-1'); // the token travels in a header
        return sseResponse([
          { name: 'snapshot', data: snapshot },
          { name: 'location', data: { orderId: 'o-1', courierId: 'c-1', stage: 'TO_RESTAURANT', lat: 22.71, lng: 75.81, progress: 0.6, recordedAt: '2026-01-01T10:01:03Z' } },
        ]);
      }),
    );
    renderApp('/orders/o-1');

    const panel = await screen.findByRole('region', { name: 'Live tracking' });
    expect(await screen.findByText(/60% of this leg/)).toBeInTheDocument();
    expect(panel).toHaveTextContent('Courier is heading to the restaurant');
    expect(panel).toHaveTextContent('22.71000, 75.81000');
    expect(panel).toHaveTextContent('Live');
  });

  it('says so when the live view is not available (for example for another customer)', async () => {
    signedIn();
    server.use(
      http.get(`${API}/api/orders/o-1`, () => HttpResponse.json(orderView({ status: 'ASSIGNED' }))),
      http.get(`${API}/api/tracking/orders/o-1/stream`, () => HttpResponse.json({ detail: 'forbidden' }, { status: 403 })),
    );
    renderApp('/orders/o-1');

    expect(await screen.findByText('Live view not available')).toBeInTheDocument();
  });

  it('stops following the stream after the delivery ends', async () => {
    signedIn();
    let opened = 0;
    server.use(
      http.get(`${API}/api/orders/o-1`, () => HttpResponse.json(orderView({ status: 'DELIVERED' }))),
      http.get(`${API}/api/tracking/orders/o-1/stream`, () => {
        opened++;
        return sseResponse([{ name: 'snapshot', data: { ...snapshot, status: 'DELIVERED' } }], false);
      }),
    );
    renderApp('/orders/o-1');

    expect(await screen.findByText('Finished')).toBeInTheDocument();
    await new Promise((resolve) => setTimeout(resolve, 300));
    expect(opened).toBe(1);
  });
});
