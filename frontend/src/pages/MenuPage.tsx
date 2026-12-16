import { useQuery } from '@tanstack/react-query';
import { Link, useParams } from 'react-router-dom';
import { fetchMenu, fetchRestaurant } from '../api/endpoints';
import type { MenuItem } from '../api/types';
import { useCart } from '../cart/CartContext';
import ReviewSummaryCard from '../components/ai/ReviewSummaryCard';
import ErrorMessage from '../components/ErrorMessage';
import { formatMoney } from '../components/format';

function groupByCategory(items: MenuItem[]): [string, MenuItem[]][] {
  const groups = new Map<string, MenuItem[]>();
  for (const item of items) {
    const key = item.category ?? 'Other';
    groups.set(key, [...(groups.get(key) ?? []), item]);
  }
  return [...groups.entries()];
}

export default function MenuPage() {
  const { id = '' } = useParams();
  const { cart, dispatch, count } = useCart();

  const restaurant = useQuery({ queryKey: ['restaurant', id], queryFn: () => fetchRestaurant(id) });
  const menu = useQuery({ queryKey: ['menu', id], queryFn: () => fetchMenu(id) });

  const quantityInCart = (itemId: string) =>
    cart.restaurantId === id ? (cart.lines.find((line) => line.itemId === itemId)?.qty ?? 0) : 0;

  return (
    <div>
      <Link to="/" className="text-sm text-orange-700 underline">
        ← All restaurants
      </Link>
      <ErrorMessage error={restaurant.error ?? menu.error} />
      {restaurant.data && (
        <header className="my-3">
          <h1 className="text-2xl font-bold">{restaurant.data.name}</h1>
          <p className="text-stone-600">
            {restaurant.data.cuisine ?? 'Various'} · {restaurant.data.address}
          </p>
          {!restaurant.data.open && (
            <p className="mt-2 rounded bg-stone-200 p-2 text-sm">This restaurant is closed right now.</p>
          )}
        </header>
      )}
      <ReviewSummaryCard restaurantId={id} />
      {menu.isPending && <p className="text-stone-500">Loading menu…</p>}
      {menu.data && menu.data.length === 0 && <p className="text-stone-500">This menu is empty.</p>}

      {menu.data &&
        restaurant.data &&
        groupByCategory(menu.data).map(([category, items]) => (
          <section key={category} className="mb-6">
            <h2 className="mb-2 text-lg font-semibold capitalize">{category}</h2>
            <ul className="space-y-2">
              {items.map((item) => {
                const orderable = item.available && restaurant.data.open;
                const inCart = quantityInCart(item.id);
                return (
                  <li
                    key={item.id}
                    className="flex items-center justify-between gap-3 rounded border border-stone-200 bg-white p-3"
                  >
                    <div>
                      <p className="font-medium">{item.name}</p>
                      {item.description && <p className="text-sm text-stone-600">{item.description}</p>}
                      <p className="text-sm">{formatMoney(item.price)}</p>
                    </div>
                    <button
                      type="button"
                      disabled={!orderable}
                      aria-label={`Add ${item.name} to cart`}
                      className="shrink-0 rounded bg-orange-600 px-3 py-1 text-sm text-white hover:bg-orange-700 disabled:opacity-40"
                      onClick={() =>
                        dispatch({
                          type: 'add',
                          restaurantId: restaurant.data.id,
                          restaurantName: restaurant.data.name,
                          item,
                        })
                      }
                    >
                      {!item.available ? 'Unavailable' : inCart > 0 ? `Add (${inCart} in cart)` : 'Add'}
                    </button>
                  </li>
                );
              })}
            </ul>
          </section>
        ))}

      {count > 0 && (
        <div className="sticky bottom-4 mt-4 flex justify-end">
          <Link to="/cart" className="rounded-full bg-stone-900 px-5 py-2 text-white shadow">
            View cart ({count})
          </Link>
        </div>
      )}
    </div>
  );
}
