import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { placeOrder } from '../api/endpoints';
import { useAuth } from '../auth/AuthContext';
import { MAX_QTY_PER_LINE } from '../cart/cartReducer';
import { useCart } from '../cart/CartContext';
import ErrorMessage from '../components/ErrorMessage';
import { formatMoney } from '../components/format';

const PAYMENT_OPTIONS = [
  { value: 'tok_success', label: 'Test card: payment succeeds' },
  { value: 'tok_declined', label: 'Test card: payment is declined' },
];

/**
 * A number field that may be empty while the customer types a new quantity. Only a valid number (1 or more) is sent
 * to the cart; leaving the field restores the real quantity. Lines are removed with the Remove button only.
 */
function QuantityInput({ id, qty, onChange }: { id: string; qty: number; onChange(qty: number): void }) {
  const [text, setText] = useState(String(qty));
  useEffect(() => setText(String(qty)), [qty]);
  return (
    <input
      id={id}
      type="number"
      min={1}
      max={MAX_QTY_PER_LINE}
      className="w-16 rounded border border-stone-300 px-2 py-1"
      value={text}
      onChange={(e) => {
        setText(e.target.value);
        const value = Number(e.target.value);
        if (e.target.value !== '' && Number.isInteger(value) && value >= 1) {
          onChange(value);
        }
      }}
      onBlur={() => setText(String(qty))}
    />
  );
}

/**
 * Cart and checkout on one page.
 *
 * Idempotent checkout: one Idempotency-Key identifies ONE intended order. It is created on the first attempt and
 * reused for every retry of the same cart (double click, network timeout, "try again" after an error), so the server
 * can never create two orders. If the customer changes the cart, address or payment, it is a different order and
 * gets a new key.
 */
export default function CartPage() {
  const { cart, dispatch, total } = useCart();
  const { user } = useAuth();
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const [address, setAddress] = useState('');
  const [payment, setPayment] = useState(PAYMENT_OPTIONS[0].value);
  const keyRef = useRef<{ signature: string; key: string } | null>(null);

  const checkout = useMutation({
    mutationFn: () => {
      const request = {
        restaurantId: cart.restaurantId ?? '',
        items: cart.lines.map((line) => ({ itemId: line.itemId, qty: line.qty })),
        deliveryAddress: address.trim(),
        paymentMethod: payment,
      };
      const signature = JSON.stringify(request);
      if (keyRef.current?.signature !== signature) {
        keyRef.current = { signature, key: crypto.randomUUID() };
      }
      return placeOrder(request, keyRef.current.key);
    },
    onSuccess: (order) => {
      keyRef.current = null;
      dispatch({ type: 'clear' });
      void queryClient.invalidateQueries({ queryKey: ['orders'] });
      navigate(`/orders/${order.id}`);
    },
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!checkout.isPending) {
      checkout.mutate();
    }
  }

  if (cart.lines.length === 0) {
    return (
      <div>
        <h1 className="mb-2 text-2xl font-bold">Your cart</h1>
        <p className="text-stone-600">Your cart is empty.</p>
        <Link to="/" className="text-orange-700 underline">
          Find something to eat
        </Link>
      </div>
    );
  }

  return (
    <div>
      <h1 className="mb-1 text-2xl font-bold">Your cart</h1>
      <p className="mb-4 text-stone-600">From {cart.restaurantName}</p>

      <ul className="space-y-2">
        {cart.lines.map((line) => (
          <li
            key={line.itemId}
            className="flex items-center justify-between gap-3 rounded border border-stone-200 bg-white p-3"
          >
            <div>
              <p className="font-medium">{line.name}</p>
              <p className="text-sm text-stone-600">{formatMoney(line.unitPrice)} each</p>
            </div>
            <div className="flex items-center gap-2">
              <label htmlFor={`qty-${line.itemId}`} className="sr-only">
                Quantity of {line.name}
              </label>
              <QuantityInput
                id={`qty-${line.itemId}`}
                qty={line.qty}
                onChange={(qty) => dispatch({ type: 'setQty', itemId: line.itemId, qty })}
              />
              <button
                type="button"
                className="text-sm text-red-700 underline"
                aria-label={`Remove ${line.name}`}
                onClick={() => dispatch({ type: 'remove', itemId: line.itemId })}
              >
                Remove
              </button>
            </div>
          </li>
        ))}
      </ul>
      <p className="mt-3 text-right text-lg font-semibold">Total: {formatMoney(total)}</p>

      {!user ? (
        <p className="mt-6 rounded border border-orange-200 bg-orange-50 p-3">
          <Link to="/login" state={{ from: '/cart' }} className="font-medium text-orange-700 underline">
            Sign in
          </Link>{' '}
          to place your order.
        </p>
      ) : (
        <form onSubmit={onSubmit} className="mt-6 space-y-3">
          <div>
            <label htmlFor="address" className="block text-sm font-medium">
              Delivery address
            </label>
            <input
              id="address"
              required
              maxLength={255}
              className="mt-1 w-full rounded border border-stone-300 px-3 py-2"
              value={address}
              onChange={(e) => setAddress(e.target.value)}
            />
          </div>
          <div>
            <label htmlFor="payment" className="block text-sm font-medium">
              Payment
            </label>
            <select
              id="payment"
              className="mt-1 w-full rounded border border-stone-300 px-3 py-2"
              value={payment}
              onChange={(e) => setPayment(e.target.value)}
            >
              {PAYMENT_OPTIONS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </select>
          </div>
          <ErrorMessage error={checkout.error} />
          <button
            type="submit"
            disabled={checkout.isPending}
            className="w-full rounded bg-orange-600 px-4 py-2 font-medium text-white hover:bg-orange-700 disabled:opacity-50"
          >
            {checkout.isPending ? 'Placing order…' : `Place order · ${formatMoney(total)}`}
          </button>
        </form>
      )}
    </div>
  );
}
