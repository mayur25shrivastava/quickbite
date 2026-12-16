import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { delay, http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { cartWith, orderView, problem, renderApp, signedIn } from '../test/render';
import { API, server } from '../test/server';

const LINES = [{ itemId: 'item-1', name: 'Margherita', unitPrice: 249, qty: 2 }];

const placed = {
  id: 'o-1', status: 'PENDING', restaurantId: 'r-1', restaurantName: 'Napoli Corner', items: [], totalAmount: 498,
  currency: 'INR', deliveryAddress: '12 Lake Road', createdAt: '2026-01-01T10:00:00Z',
};

/** Records the Idempotency-Key of every POST /api/orders and answers with the given responses, in order. */
function fakeOrderApi(answers: (() => Response | Promise<Response>)[]) {
  const keys: string[] = [];
  const bodies: unknown[] = [];
  let call = 0;
  server.use(
    http.post(`${API}/api/orders`, async ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key') ?? '');
      bodies.push(await request.json());
      const answer = answers[Math.min(call++, answers.length - 1)];
      return answer();
    }),
    http.get(`${API}/api/orders/:id`, () => HttpResponse.json(orderView({ status: 'PENDING' }))),
  );
  return { keys, bodies };
}

describe('CartPage', () => {
  it('shows an empty cart', async () => {
    renderApp('/cart');

    expect(await screen.findByText('Your cart is empty.')).toBeInTheDocument();
  });

  it('lists the lines with the total and lets the customer change the quantity or remove a line', async () => {
    cartWith('r-1', 'Napoli Corner', [...LINES, { itemId: 'item-2', name: 'Cola', unitPrice: 40, qty: 1 }]);
    renderApp('/cart');

    expect(await screen.findByText('From Napoli Corner')).toBeInTheDocument();
    expect(screen.getByText(/Total: .*538/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Remove Cola' }));

    expect(screen.queryByText('Cola')).not.toBeInTheDocument();
    expect(screen.getByText(/Total: .*498/)).toBeInTheDocument();
  });

  it('asks a signed-out customer to sign in instead of showing the checkout form', async () => {
    cartWith('r-1', 'Napoli Corner', LINES);
    renderApp('/cart');

    expect(await within(await screen.findByRole('main')).findByRole('link', { name: 'Sign in' })).toBeInTheDocument();
    expect(screen.queryByLabelText('Delivery address')).not.toBeInTheDocument();
  });

  it('places the order with an Idempotency-Key, clears the cart and opens the order page', async () => {
    signedIn();
    cartWith('r-1', 'Napoli Corner', LINES);
    const api = fakeOrderApi([() => HttpResponse.json(placed, { status: 201 })]);
    renderApp('/cart');

    await userEvent.type(await screen.findByLabelText('Delivery address'), '12 Lake Road');
    await userEvent.click(screen.getByRole('button', { name: /Place order/ }));

    expect(await screen.findByRole('heading', { name: 'Napoli Corner' })).toBeInTheDocument();
    expect(api.keys).toHaveLength(1);
    expect(api.keys[0]).toMatch(/^[0-9a-f-]{36}$/);
    expect(api.bodies[0]).toEqual({
      restaurantId: 'r-1',
      items: [{ itemId: 'item-1', qty: 2 }],
      deliveryAddress: '12 Lake Road',
      paymentMethod: 'tok_success',
    });
    expect(JSON.parse(localStorage.getItem('quickbite.cart') ?? '{}').lines).toEqual([]);
  });

  it('a retry after a failure uses the SAME Idempotency-Key', async () => {
    signedIn();
    cartWith('r-1', 'Napoli Corner', LINES);
    const api = fakeOrderApi([() => problem(503, 'Catalog is not available right now'), () => HttpResponse.json(placed, { status: 201 })]);
    renderApp('/cart');

    await userEvent.type(await screen.findByLabelText('Delivery address'), '12 Lake Road');
    await userEvent.click(screen.getByRole('button', { name: /Place order/ }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Catalog is not available right now');
    await userEvent.click(screen.getByRole('button', { name: /Place order/ }));

    await screen.findByRole('heading', { name: 'Napoli Corner' });
    expect(api.keys).toHaveLength(2);
    expect(api.keys[1]).toBe(api.keys[0]);
  });

  it('changing the cart after a failure is a different order and gets a NEW key', async () => {
    signedIn();
    cartWith('r-1', 'Napoli Corner', LINES);
    const api = fakeOrderApi([() => problem(503, 'try later'), () => HttpResponse.json(placed, { status: 201 })]);
    renderApp('/cart');

    await userEvent.type(await screen.findByLabelText('Delivery address'), '12 Lake Road');
    await userEvent.click(screen.getByRole('button', { name: /Place order/ }));
    await screen.findByRole('alert');
    await userEvent.clear(screen.getByLabelText('Quantity of Margherita'));
    await userEvent.type(screen.getByLabelText('Quantity of Margherita'), '3');
    await userEvent.click(screen.getByRole('button', { name: /Place order/ }));

    await screen.findByRole('heading', { name: 'Napoli Corner' });
    expect(api.keys).toHaveLength(2);
    expect(api.keys[1]).not.toBe(api.keys[0]);
  });

  it('a double click sends only one request', async () => {
    signedIn();
    cartWith('r-1', 'Napoli Corner', LINES);
    const api = fakeOrderApi([async () => {
      await delay(100);
      return HttpResponse.json(placed, { status: 201 });
    }]);
    renderApp('/cart');

    await userEvent.type(await screen.findByLabelText('Delivery address'), '12 Lake Road');
    const button = screen.getByRole('button', { name: /Place order/ });
    await userEvent.dblClick(button);

    await screen.findByRole('heading', { name: 'Napoli Corner' });
    expect(api.keys).toHaveLength(1);
  });

  it('shows the validation errors of the server next to the message', async () => {
    signedIn();
    cartWith('r-1', 'Napoli Corner', LINES);
    fakeOrderApi([() => problem(400, 'Validation failed', { errors: { paymentMethod: 'invalid' } })]);
    renderApp('/cart');

    await userEvent.type(await screen.findByLabelText('Delivery address'), '12 Lake Road');
    await userEvent.click(screen.getByRole('button', { name: /Place order/ }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Validation failed');
    expect(alert).toHaveTextContent('paymentMethod: invalid');
    await waitFor(() => expect(screen.getByRole('button', { name: /Place order/ })).toBeEnabled());
  });
});
