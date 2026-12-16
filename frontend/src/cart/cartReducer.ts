import type { MenuItem } from '../api/types';

export interface CartLine {
  itemId: string;
  name: string;
  unitPrice: number;
  qty: number;
}

/** A cart holds items of ONE restaurant (an order belongs to one restaurant). */
export interface CartState {
  restaurantId: string | null;
  restaurantName: string | null;
  lines: CartLine[];
}

export const EMPTY_CART: CartState = { restaurantId: null, restaurantName: null, lines: [] };

export const MAX_QTY_PER_LINE = 50; // same limit as the order API

export type CartAction =
  | { type: 'add'; restaurantId: string; restaurantName: string; item: MenuItem }
  | { type: 'setQty'; itemId: string; qty: number }
  | { type: 'remove'; itemId: string }
  | { type: 'clear' };

export function cartReducer(state: CartState, action: CartAction): CartState {
  switch (action.type) {
    case 'add': {
      // Adding from another restaurant starts a new cart.
      const base = state.restaurantId === action.restaurantId ? state : EMPTY_CART;
      const existing = base.lines.find((line) => line.itemId === action.item.id);
      const lines = existing
        ? base.lines.map((line) =>
            line.itemId === action.item.id ? { ...line, qty: Math.min(line.qty + 1, MAX_QTY_PER_LINE) } : line,
          )
        : [...base.lines, { itemId: action.item.id, name: action.item.name, unitPrice: action.item.price, qty: 1 }];
      return { restaurantId: action.restaurantId, restaurantName: action.restaurantName, lines };
    }
    case 'setQty': {
      const qty = Math.min(Math.floor(action.qty), MAX_QTY_PER_LINE);
      const lines =
        qty < 1
          ? state.lines.filter((line) => line.itemId !== action.itemId)
          : state.lines.map((line) => (line.itemId === action.itemId ? { ...line, qty } : line));
      return lines.length === 0 ? EMPTY_CART : { ...state, lines };
    }
    case 'remove': {
      const lines = state.lines.filter((line) => line.itemId !== action.itemId);
      return lines.length === 0 ? EMPTY_CART : { ...state, lines };
    }
    case 'clear':
      return EMPTY_CART;
  }
}

/** Total in the smallest unit (paise/cents), so adding prices never produces 0.30000000000000004. */
export function cartTotal(lines: CartLine[]): number {
  const cents = lines.reduce((sum, line) => sum + Math.round(line.unitPrice * 100) * line.qty, 0);
  return cents / 100;
}

export function cartCount(lines: CartLine[]): number {
  return lines.reduce((sum, line) => sum + line.qty, 0);
}
