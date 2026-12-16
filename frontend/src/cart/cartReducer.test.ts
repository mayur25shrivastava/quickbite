import { describe, expect, it } from 'vitest';
import type { MenuItem } from '../api/types';
import { cartCount, cartReducer, cartTotal, EMPTY_CART, MAX_QTY_PER_LINE, type CartState } from './cartReducer';

const pizza: MenuItem = { id: 'i1', restaurantId: 'r1', name: 'Pizza', description: null, price: 249, category: null, available: true };
const cola: MenuItem = { ...pizza, id: 'i2', name: 'Cola', price: 40 };
const otherPizza: MenuItem = { ...pizza, id: 'i9', restaurantId: 'r2', name: 'Other pizza' };

const add = (state: CartState, item: MenuItem, restaurantId = 'r1', name = 'Napoli') =>
  cartReducer(state, { type: 'add', restaurantId, restaurantName: name, item });

describe('cartReducer', () => {
  it('adds a new item with quantity 1 and remembers the restaurant', () => {
    const state = add(EMPTY_CART, pizza);

    expect(state.restaurantId).toBe('r1');
    expect(state.restaurantName).toBe('Napoli');
    expect(state.lines).toEqual([{ itemId: 'i1', name: 'Pizza', unitPrice: 249, qty: 1 }]);
  });

  it('adding the same item again increases its quantity', () => {
    const state = add(add(EMPTY_CART, pizza), pizza);

    expect(state.lines).toHaveLength(1);
    expect(state.lines[0].qty).toBe(2);
  });

  it('never goes above the maximum quantity of the order API', () => {
    let state = add(EMPTY_CART, pizza);
    state = cartReducer(state, { type: 'setQty', itemId: 'i1', qty: MAX_QTY_PER_LINE });
    state = add(state, pizza);

    expect(state.lines[0].qty).toBe(MAX_QTY_PER_LINE);
  });

  it('adding from another restaurant starts a new cart', () => {
    const state = add(add(EMPTY_CART, pizza), otherPizza, 'r2', 'Other');

    expect(state.restaurantId).toBe('r2');
    expect(state.lines.map((line) => line.itemId)).toEqual(['i9']);
  });

  it('sets a quantity, and quantity 0 removes the line', () => {
    let state = add(add(EMPTY_CART, pizza), cola);
    state = cartReducer(state, { type: 'setQty', itemId: 'i2', qty: 3 });
    expect(state.lines.find((line) => line.itemId === 'i2')?.qty).toBe(3);

    state = cartReducer(state, { type: 'setQty', itemId: 'i2', qty: 0 });
    expect(state.lines.map((line) => line.itemId)).toEqual(['i1']);
  });

  it('removing the last line empties the whole cart, including the restaurant', () => {
    const state = cartReducer(add(EMPTY_CART, pizza), { type: 'remove', itemId: 'i1' });

    expect(state).toEqual(EMPTY_CART);
  });

  it('clear empties the cart', () => {
    expect(cartReducer(add(EMPTY_CART, pizza), { type: 'clear' })).toEqual(EMPTY_CART);
  });

  it('adds up prices without floating point noise', () => {
    const lines = [
      { itemId: 'a', name: 'a', unitPrice: 0.1, qty: 3 },
      { itemId: 'b', name: 'b', unitPrice: 0.2, qty: 1 },
    ];

    expect(cartTotal(lines)).toBe(0.5);
    expect(cartCount(lines)).toBe(4);
  });
});
