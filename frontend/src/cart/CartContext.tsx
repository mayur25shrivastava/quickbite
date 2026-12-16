import { createContext, useContext, useEffect, useMemo, useReducer, type Dispatch, type ReactNode } from 'react';
import { cartCount, cartReducer, cartTotal, EMPTY_CART, type CartAction, type CartState } from './cartReducer';

const STORAGE_KEY = 'quickbite.cart';

function load(): CartState {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? (JSON.parse(raw) as CartState) : EMPTY_CART;
  } catch {
    return EMPTY_CART;
  }
}

interface CartValue {
  cart: CartState;
  dispatch: Dispatch<CartAction>;
  count: number;
  total: number;
}

const CartContext = createContext<CartValue | null>(null);

export function CartProvider({ children }: { children: ReactNode }) {
  const [cart, dispatch] = useReducer(cartReducer, undefined, load);

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(cart));
    } catch {
      // storage blocked: the cart just does not survive a reload
    }
  }, [cart]);

  const value = useMemo(
    () => ({ cart, dispatch, count: cartCount(cart.lines), total: cartTotal(cart.lines) }),
    [cart],
  );
  return <CartContext.Provider value={value}>{children}</CartContext.Provider>;
}

export function useCart(): CartValue {
  const value = useContext(CartContext);
  if (!value) {
    throw new Error('useCart must be used inside CartProvider');
  }
  return value;
}
