import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { menuItem, renderApp } from '../test/render';
import { API, server } from '../test/server';

const restaurant = (open = true) => ({
  id: 'r-1', name: 'Napoli Corner', cuisine: 'italian', address: '1 Lake Road', open, ratingAvg: 4.5, ratingCount: 10,
});

function fakeCatalog(open = true) {
  server.use(
    http.get(`${API}/api/catalog/restaurants/r-1`, () => HttpResponse.json(restaurant(open))),
    http.get(`${API}/api/catalog/restaurants/r-1/menu`, () => HttpResponse.json([
      menuItem(),
      menuItem({ id: 'item-2', name: 'Cola', category: 'drinks', price: 40 }),
      menuItem({ id: 'item-3', name: 'Tiramisu', category: 'dessert', available: false }),
    ])),
  );
}

describe('MenuPage', () => {
  it('shows the menu grouped by category with prices', async () => {
    fakeCatalog();
    renderApp('/restaurants/r-1');

    expect(await screen.findByRole('heading', { name: 'Napoli Corner' })).toBeInTheDocument();
    expect(await screen.findByRole('heading', { name: 'pizza' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'drinks' })).toBeInTheDocument();
    expect(screen.getByText('Margherita')).toBeInTheDocument();
    expect(screen.getAllByText(/249/).length).toBeGreaterThan(0);
    expect(screen.getByText(/40/)).toBeInTheDocument();
  });

  it('adds items to the cart and shows the count in the header', async () => {
    fakeCatalog();
    renderApp('/restaurants/r-1');

    const add = await screen.findByRole('button', { name: 'Add Margherita to cart' });
    await userEvent.click(add);
    await userEvent.click(add);

    expect(screen.getByRole('link', { name: 'Cart (2)' })).toBeInTheDocument();
    expect(add).toHaveTextContent('Add (2 in cart)');
  });

  it('does not let the customer add an unavailable item', async () => {
    fakeCatalog();
    renderApp('/restaurants/r-1');

    expect(await screen.findByRole('button', { name: 'Add Tiramisu to cart' })).toBeDisabled();
  });

  it('does not let the customer order from a closed restaurant', async () => {
    fakeCatalog(false);
    renderApp('/restaurants/r-1');

    expect(await screen.findByText('This restaurant is closed right now.')).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Add Margherita to cart' })).toBeDisabled();
  });

  it('shows the error when the restaurant does not exist', async () => {
    server.use(
      http.get(`${API}/api/catalog/restaurants/r-1`, () => HttpResponse.json({ detail: 'Restaurant not found' }, { status: 404 })),
      http.get(`${API}/api/catalog/restaurants/r-1/menu`, () => HttpResponse.json({ detail: 'Restaurant not found' }, { status: 404 })),
    );
    renderApp('/restaurants/r-1');

    expect(await screen.findByRole('alert')).toHaveTextContent('Restaurant not found');
  });
});
