import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { menuItem, orderView, problem, renderApp, signedIn } from '../test/render';
import { API, server } from '../test/server';

const restaurantsPage = (content: unknown[] = []) =>
  http.get(`${API}/api/catalog/restaurants`, () => HttpResponse.json({ content, page: 0, size: 12, totalElements: content.length, totalPages: 1 }));

const recommendation = (overrides = {}) => ({
  itemId: 'i-3', name: 'Pad Thai', restaurantId: 'r-2', restaurantName: 'Thai Garden', cuisine: 'thai', category: 'main', price: 299,
  reason: 'Similar to your thai orders', ...overrides,
});

describe('Recommendations on the restaurant list', () => {
  it('shows dishes with the reason and links to their restaurant', async () => {
    signedIn();
    server.use(restaurantsPage(), http.get(`${API}/api/ai/recommendations`, ({ request }) => {
      expect(new URL(request.url).searchParams.get('limit')).toBe('5');
      return HttpResponse.json({ source: 'LLM', items: [recommendation()] });
    }));
    renderApp('/');

    const panel = await screen.findByRole('region', { name: 'Recommendations' });
    expect(panel).toHaveTextContent('Recommended for you');
    expect(panel).toHaveTextContent('Pad Thai');
    expect(panel).toHaveTextContent('Thai Garden');
    expect(panel).toHaveTextContent('Similar to your thai orders');
    expect(screen.getByRole('link', { name: /Pad Thai/ })).toHaveAttribute('href', '/restaurants/r-2');
  });

  it('calls the list popular when the customer has no history yet', async () => {
    signedIn();
    server.use(restaurantsPage(), http.get(`${API}/api/ai/recommendations`, () =>
      HttpResponse.json({ source: 'POPULAR', items: [recommendation({ reason: 'Popular with other customers' })] })));
    renderApp('/');

    expect(await screen.findByRole('heading', { name: 'Popular right now' })).toBeInTheDocument();
  });

  it('shows nothing, and no error, when the recommendations fail or are empty', async () => {
    signedIn();
    server.use(restaurantsPage(), http.get(`${API}/api/ai/recommendations`, () => problem(503, 'down')));
    renderApp('/');

    expect(await screen.findByText('No restaurants found.')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
    expect(screen.queryByRole('region', { name: 'Recommendations' })).not.toBeInTheDocument();
  });

  it('does not even ask when nobody is signed in', async () => {
    let asked = 0;
    server.use(restaurantsPage(), http.get(`${API}/api/ai/recommendations`, () => {
      asked++;
      return HttpResponse.json({ source: 'POPULAR', items: [recommendation()] });
    }));
    renderApp('/');

    expect(await screen.findByText('No restaurants found.')).toBeInTheDocument();
    expect(asked).toBe(0);
    expect(screen.queryByRole('region', { name: 'Recommendations' })).not.toBeInTheDocument();
  });
});

describe('Review summary on the menu page', () => {
  const restaurant = { id: 'r-1', name: 'Napoli Corner', cuisine: 'italian', address: '1 Lake Road', open: true, ratingAvg: 4.5, ratingCount: 10 };
  const catalog = () =>
    server.use(
      http.get(`${API}/api/catalog/restaurants/r-1`, () => HttpResponse.json(restaurant)),
      http.get(`${API}/api/catalog/restaurants/r-1/menu`, () => HttpResponse.json([menuItem()])),
    );

  it('shows rating, summary and topics to anyone', async () => {
    catalog();
    server.use(http.get(`${API}/api/ai/restaurants/r-1/review-summary`, ({ request }) => {
      expect(request.headers.get('Authorization')).toBeNull();   // public: no token is sent
      return HttpResponse.json({
        restaurantId: 'r-1', reviewCount: 3, avgRating: 4.33, positive: 2, neutral: 0, negative: 1,
        aspects: { food: { positive: 2, neutral: 0, negative: 0 }, delivery: { positive: 0, neutral: 0, negative: 1 }, price: { positive: 0, neutral: 1, negative: 0 } },
        summary: '4.3/5 from 3 reviews. Customers like: food (2).', updatedAt: '2026-01-01T10:00:00Z',
      });
    }));
    renderApp('/restaurants/r-1');

    const card = await screen.findByRole('region', { name: 'Reviews' });
    expect(card).toHaveTextContent('★ 4.3');
    expect(card).toHaveTextContent('(3 reviews)');
    expect(card).toHaveTextContent('4.3/5 from 3 reviews. Customers like: food (2).');
    expect(screen.getByRole('list', { name: 'Topics' })).toHaveTextContent('food: 2 positive, 0 negative');
    expect(screen.getByRole('list', { name: 'Topics' })).toHaveTextContent('delivery: 0 positive, 1 negative');
    expect(screen.getByRole('list', { name: 'Topics' })).not.toHaveTextContent('price');   // neutral only: not a topic worth showing
  });

  it('says there are no reviews yet', async () => {
    catalog();
    renderApp('/restaurants/r-1');

    expect(await screen.findByText('No reviews yet.')).toBeInTheDocument();
  });

  it('keeps the menu working when the review service is down', async () => {
    catalog();
    server.use(http.get(`${API}/api/ai/restaurants/r-1/review-summary`, () => problem(503, 'down')));
    renderApp('/restaurants/r-1');

    expect(await screen.findByText('Margherita')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Reviews' })).not.toBeInTheDocument();
  });
});

describe('Review form on a delivered order', () => {
  const deliveredOrder = () =>
    server.use(
      http.get(`${API}/api/orders/o-1`, () => HttpResponse.json(orderView({ status: 'DELIVERED' }))),
      http.get(`${API}/api/tracking/orders/o-1/stream`, () => HttpResponse.json({ detail: 'forbidden' }, { status: 403 })),
    );

  it('sends the rating and the text and thanks the customer', async () => {
    signedIn();
    deliveredOrder();
    let body: unknown;
    server.use(http.post(`${API}/api/ai/reviews`, async ({ request }) => {
      body = await request.json();
      return HttpResponse.json({ id: 'rv-1', orderId: 'o-1', restaurantId: 'r-1', rating: 4, status: 'PENDING' }, { status: 202 });
    }));
    renderApp('/orders/o-1');

    const form = await screen.findByRole('form', { name: 'Rate your order' });
    await userEvent.click(screen.getByRole('radio', { name: '4 stars' }));
    await userEvent.type(screen.getByLabelText('Your review'), '  Tasty and fast  ');
    await userEvent.click(screen.getByRole('button', { name: 'Send review' }));

    expect(await screen.findByText(/Thank you! Your review was received/)).toBeInTheDocument();
    expect(body).toEqual({ orderId: 'o-1', rating: 4, text: 'Tasty and fast' });
    expect(form).not.toBeInTheDocument();
  });

  it('asks for a rating and a text before anything is sent', async () => {
    signedIn();
    deliveredOrder();
    let sent = 0;
    server.use(http.post(`${API}/api/ai/reviews`, () => {
      sent++;
      return HttpResponse.json({}, { status: 202 });
    }));
    renderApp('/orders/o-1');

    await userEvent.click(await screen.findByRole('button', { name: 'Send review' }));
    expect(screen.getByRole('alert')).toHaveTextContent('choose a rating');
    await userEvent.click(screen.getByRole('radio', { name: '5 stars' }));
    await userEvent.click(screen.getByRole('button', { name: 'Send review' }));
    expect(screen.getByRole('alert')).toHaveTextContent('write a few words');
    expect(sent).toBe(0);
  });

  it('shows the server message when the order was already reviewed', async () => {
    signedIn();
    deliveredOrder();
    server.use(http.post(`${API}/api/ai/reviews`, () => problem(409, 'This order has already been reviewed')));
    renderApp('/orders/o-1');

    await userEvent.click(await screen.findByRole('radio', { name: '5 stars' }));
    await userEvent.type(screen.getByLabelText('Your review'), 'Great');
    await userEvent.click(screen.getByRole('button', { name: 'Send review' }));

    expect(await screen.findByText('This order has already been reviewed')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Send review' })).toBeEnabled();
  });

  it('is not offered before the delivery, but help is', async () => {
    signedIn();
    server.use(http.get(`${API}/api/orders/o-1`, () => HttpResponse.json(orderView({ status: 'CONFIRMED' }))));
    renderApp('/orders/o-1');

    expect(await screen.findByRole('link', { name: 'Need help with this order?' })).toHaveAttribute('href', '/support?orderId=o-1');
    expect(screen.queryByRole('form', { name: 'Rate your order' })).not.toBeInTheDocument();
  });
});
