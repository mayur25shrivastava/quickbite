import { useQuery } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { fetchRestaurants } from '../api/endpoints';
import RecommendationsPanel from '../components/ai/RecommendationsPanel';
import ErrorMessage from '../components/ErrorMessage';
import Pager from '../components/Pager';

export default function RestaurantsPage() {
  const [search, setSearch] = useState('');
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);

  const restaurants = useQuery({
    queryKey: ['restaurants', query, page],
    queryFn: () => fetchRestaurants(query, page),
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    setPage(0);
    setQuery(search);
  }

  return (
    <div>
      <RecommendationsPanel />
      <h1 className="mb-4 text-2xl font-bold">Restaurants</h1>
      <form onSubmit={onSubmit} className="mb-4 flex gap-2" role="search">
        <label htmlFor="search" className="sr-only">
          Search restaurants
        </label>
        <input
          id="search"
          className="flex-1 rounded border border-stone-300 px-3 py-2"
          placeholder="Search by name"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />
        <button type="submit" className="rounded bg-orange-600 px-4 py-2 text-white hover:bg-orange-700">
          Search
        </button>
      </form>

      {restaurants.isPending && <p className="text-stone-500">Loading restaurants…</p>}
      <ErrorMessage error={restaurants.error} />
      {restaurants.data && restaurants.data.content.length === 0 && (
        <p className="text-stone-500">No restaurants found.</p>
      )}
      <ul className="grid gap-3 sm:grid-cols-2">
        {restaurants.data?.content.map((restaurant) => (
          <li key={restaurant.id}>
            <Link
              to={`/restaurants/${restaurant.id}`}
              className="block rounded border border-stone-200 bg-white p-4 hover:border-orange-300"
            >
              <div className="flex items-start justify-between gap-2">
                <h2 className="font-semibold">{restaurant.name}</h2>
                {!restaurant.open && <span className="rounded bg-stone-200 px-2 py-0.5 text-xs">Closed</span>}
              </div>
              <p className="text-sm text-stone-600">{restaurant.cuisine ?? 'Various'}</p>
              <p className="text-sm text-stone-500">{restaurant.address}</p>
            </Link>
          </li>
        ))}
      </ul>
      {restaurants.data && (
        <Pager page={page} totalPages={restaurants.data.totalPages} onChange={setPage} />
      )}
    </div>
  );
}
