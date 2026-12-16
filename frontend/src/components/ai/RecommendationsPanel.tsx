import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { fetchRecommendations } from '../../api/endpoints';
import { useAuth } from '../../auth/AuthContext';
import { formatMoney } from '../format';

/**
 * "Recommended for you" for signed-in customers. It is an extra: while loading, when the call fails or when there is nothing
 * to suggest, it shows nothing at all, so the restaurant list never gets worse because the AI part is slow or down.
 */
export default function RecommendationsPanel() {
  const { user } = useAuth();
  const recommendations = useQuery({
    queryKey: ['recommendations'],
    queryFn: () => fetchRecommendations(5),
    enabled: user !== null,
    retry: false,
    staleTime: 60_000,
  });

  if (!user || !recommendations.data || recommendations.data.items.length === 0) {
    return null;
  }
  const popular = recommendations.data.source === 'POPULAR';
  return (
    <section aria-label="Recommendations" className="mb-6">
      <h2 className="mb-2 text-lg font-semibold">{popular ? 'Popular right now' : 'Recommended for you'}</h2>
      <ul className="grid gap-2 sm:grid-cols-2">
        {recommendations.data.items.map((item) => (
          <li key={item.itemId}>
            <Link
              to={`/restaurants/${item.restaurantId}`}
              className="block rounded border border-orange-200 bg-orange-50 p-3 hover:border-orange-400"
            >
              <p className="font-medium">{item.name}</p>
              <p className="text-sm text-stone-600">
                {item.restaurantName} · {formatMoney(item.price)}
              </p>
              <p className="text-sm text-orange-800">{item.reason}</p>
            </Link>
          </li>
        ))}
      </ul>
    </section>
  );
}
