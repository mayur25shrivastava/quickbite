import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import type { Ticket } from '../api/types';
import { problem, renderApp, signedIn } from '../test/render';
import { API, server } from '../test/server';

const ticket = (overrides: Partial<Ticket> = {}): Ticket => ({
  id: 't-1', userId: 'u-1', orderId: null, text: 'Where is my order?', status: 'OPEN', category: null, priority: null,
  handoffReason: null, autoReply: null, confidence: null, source: null, resolution: null,
  createdAt: '2026-01-01T10:00:00Z', triagedAt: null, closedAt: null, ...overrides,
});

describe('SupportPage', () => {
  it('needs a signed-in customer', async () => {
    renderApp('/support');

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('lists the customer\'s tickets with the answer or the hand-off', async () => {
    signedIn();
    server.use(http.get(`${API}/api/ai/tickets/mine`, () => HttpResponse.json([
      ticket({ id: 't-3', text: 'Someone used my card', status: 'HANDED_OFF', handoffReason: 'SENSITIVE', category: 'OTHER' }),
      ticket({ id: 't-2', text: 'Where is my order?', status: 'AUTO_REPLIED', autoReply: 'You can follow your order live on the order page.' }),
      ticket({ id: 't-1', text: 'Thanks for the quick delivery', status: 'CLOSED', resolution: 'Passed on to the restaurant.' }),
    ])));
    renderApp('/support');

    await screen.findByText('Someone used my card');
    const list = screen.getByRole('region', { name: 'Your tickets' });
    expect(list).toHaveTextContent('A member of our team will look at this');
    expect(list).toHaveTextContent('We marked it as urgent.');
    expect(list).not.toHaveTextContent('SENSITIVE');                 // internal codes are not shown
    expect(list).toHaveTextContent('Automatic answer');
    expect(list).toHaveTextContent('You can follow your order live on the order page.');
    expect(list).toHaveTextContent('Passed on to the restaurant.');
  });

  it('opens a ticket and follows it until the triage is done', async () => {
    signedIn();
    let created: Ticket | null = null;
    let polls = 0;
    let body: unknown;
    server.use(
      http.get(`${API}/api/ai/tickets/mine`, () => {
        if (!created) {
          return HttpResponse.json([]);
        }
        polls++;
        return HttpResponse.json([polls < 2 ? created : { ...created, status: 'AUTO_REPLIED', autoReply: 'Track it on the order page.' }]);
      }),
      http.post(`${API}/api/ai/tickets`, async ({ request }) => {
        body = await request.json();
        created = ticket();
        return HttpResponse.json(created, { status: 202 });
      }),
    );
    renderApp('/support');

    expect(await screen.findByText('No messages yet.')).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('How can we help?'), '  Where is my order?  ');
    await userEvent.click(screen.getByRole('button', { name: 'Send' }));

    expect(await screen.findByText('We are reading your message…')).toBeInTheDocument();
    expect(body).toEqual({ text: 'Where is my order?' });
    expect(await screen.findByText('Track it on the order page.', {}, { timeout: 6000 })).toBeInTheDocument();
    expect(screen.getByLabelText('How can we help?')).toHaveValue('');
  }, 15000);

  it('attaches the order when it comes from an order page', async () => {
    signedIn();
    let body: unknown;
    server.use(
      http.get(`${API}/api/ai/tickets/mine`, () => HttpResponse.json([])),
      http.post(`${API}/api/ai/tickets`, async ({ request }) => {
        body = await request.json();
        return HttpResponse.json(ticket({ orderId: '11111111-2222-3333-4444-555555555555' }), { status: 202 });
      }),
    );
    renderApp('/support?orderId=11111111-2222-3333-4444-555555555555');

    expect(await screen.findByRole('link', { name: '11111111' })).toHaveAttribute('href', '/orders/11111111-2222-3333-4444-555555555555');
    await userEvent.type(screen.getByLabelText('How can we help?'), 'The pizza was cold');
    await userEvent.click(screen.getByRole('button', { name: 'Send' }));

    await waitFor(() => expect(body).toEqual({ text: 'The pizza was cold', orderId: '11111111-2222-3333-4444-555555555555' }));
  });

  it('does not send an empty message and shows server errors', async () => {
    signedIn();
    let posts = 0;
    server.use(
      http.get(`${API}/api/ai/tickets/mine`, () => HttpResponse.json([])),
      http.post(`${API}/api/ai/tickets`, () => {
        posts++;
        return problem(429, 'Too many tickets in the last hour. Please wait a little.');
      }),
    );
    renderApp('/support');

    const form = await screen.findByRole('form', { name: 'New ticket' });
    await userEvent.click(within(form).getByRole('button', { name: 'Send' }));
    expect(within(form).getByRole('alert')).toHaveTextContent('describe what you need help with');
    expect(posts).toBe(0);

    await userEvent.type(within(form).getByLabelText('How can we help?'), 'hello');
    await userEvent.click(within(form).getByRole('button', { name: 'Send' }));
    expect(await within(form).findByText(/Too many tickets/)).toBeInTheDocument();
  });
});
