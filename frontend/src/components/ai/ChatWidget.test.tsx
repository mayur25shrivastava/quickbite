import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { problem, renderApp, signedIn } from '../../test/render';
import { API, server } from '../../test/server';

const emptyRestaurants = () =>
  server.use(http.get(`${API}/api/catalog/restaurants`, () => HttpResponse.json({ content: [], page: 0, size: 12, totalElements: 0, totalPages: 0 })));

async function openAssistant() {
  await userEvent.click(await screen.findByRole('button', { name: 'Ask QuickBite' }));
  return screen.getByRole('region', { name: 'Assistant' });
}

describe('ChatWidget', () => {
  it('is only offered to signed-in customers', async () => {
    emptyRestaurants();
    renderApp('/');

    expect(await screen.findByText('No restaurants found.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Ask QuickBite' })).not.toBeInTheDocument();
  });

  it('sends the question and shows the answer with the facts it used', async () => {
    signedIn();
    emptyRestaurants();
    let body: unknown;
    server.use(http.post(`${API}/api/ai/chat`, async ({ request }) => {
      body = await request.json();
      expect(request.headers.get('Authorization')).toBe('Bearer access-1');
      return HttpResponse.json({
        answer: 'The Margherita is vegetarian. [1]',
        citations: [{ index: 1, sourceType: 'menu', sourceId: 'i-1', title: 'Margherita (Napoli Corner)' }],
        degraded: false, cached: false, promptVersion: 1,
      });
    }));
    renderApp('/');

    const panel = await openAssistant();
    await userEvent.type(within(panel).getByLabelText('Your question'), '  Is the margherita vegetarian?  ');
    await userEvent.click(within(panel).getByRole('button', { name: 'Send' }));

    expect(await within(panel).findByText('The Margherita is vegetarian. [1]')).toBeInTheDocument();
    expect(within(panel).getByText('Is the margherita vegetarian?')).toBeInTheDocument();   // trimmed, shown as the customer's message
    expect(within(panel).getByRole('list', { name: 'Sources' })).toHaveTextContent('[1] Margherita (Napoli Corner)');
    expect(body).toEqual({ message: 'Is the margherita vegetarian?' });
    expect(within(panel).getByLabelText('Your question')).toHaveValue('');
  });

  it('shows an answer as text, never as HTML', async () => {
    signedIn();
    emptyRestaurants();
    server.use(http.post(`${API}/api/ai/chat`, () => HttpResponse.json({
      answer: '<img src=x onerror="alert(1)"> <b>bold</b>', citations: [], degraded: false, cached: false, promptVersion: 1,
    })));
    renderApp('/');

    const panel = await openAssistant();
    await userEvent.type(within(panel).getByLabelText('Your question'), 'hi');
    await userEvent.click(within(panel).getByRole('button', { name: 'Send' }));

    expect(await within(panel).findByText('<img src=x onerror="alert(1)"> <b>bold</b>')).toBeInTheDocument();
    expect(panel.querySelector('img')).toBeNull();
    expect(panel.querySelector('b')).toBeNull();
  });

  it('says so when the assistant is in limited mode', async () => {
    signedIn();
    emptyRestaurants();
    server.use(http.post(`${API}/api/ai/chat`, () => HttpResponse.json({
      answer: 'Margherita - vegetarian pizza. [1]', citations: [], degraded: true, cached: false, promptVersion: null,
    })));
    renderApp('/');

    const panel = await openAssistant();
    await userEvent.type(within(panel).getByLabelText('Your question'), 'vegetarian?');
    await userEvent.click(within(panel).getByRole('button', { name: 'Send' }));

    expect(await within(panel).findByText(/limited mode/)).toBeInTheDocument();
  });

  it('shows the rate-limit message and lets the customer try again', async () => {
    signedIn();
    emptyRestaurants();
    let calls = 0;
    server.use(http.post(`${API}/api/ai/chat`, () => {
      calls++;
      return calls === 1
        ? problem(429, 'Too many questions. Please wait a minute and try again.')
        : HttpResponse.json({ answer: 'Hello!', citations: [], degraded: false, cached: false, promptVersion: 1 });
    }));
    renderApp('/');

    const panel = await openAssistant();
    await userEvent.type(within(panel).getByLabelText('Your question'), 'one');
    await userEvent.click(within(panel).getByRole('button', { name: 'Send' }));
    expect(await within(panel).findByRole('alert')).toHaveTextContent('Too many questions');

    await userEvent.type(within(panel).getByLabelText('Your question'), 'two');
    await userEvent.click(within(panel).getByRole('button', { name: 'Send' }));
    expect(await within(panel).findByText('Hello!')).toBeInTheDocument();
    await waitFor(() => expect(within(panel).queryByRole('alert')).not.toBeInTheDocument());
  });

  it('does not send an empty question and can be closed', async () => {
    signedIn();
    emptyRestaurants();
    renderApp('/');

    const panel = await openAssistant();
    expect(within(panel).getByRole('button', { name: 'Send' })).toBeDisabled();
    await userEvent.type(within(panel).getByLabelText('Your question'), '   ');
    expect(within(panel).getByRole('button', { name: 'Send' })).toBeDisabled();

    await userEvent.click(screen.getByRole('button', { name: 'Close assistant' }));
    expect(screen.queryByRole('region', { name: 'Assistant' })).not.toBeInTheDocument();
  });
});
