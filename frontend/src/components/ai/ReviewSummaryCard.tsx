import { useQuery } from '@tanstack/react-query';
import { fetchReviewSummary } from '../../api/endpoints';

/** What customers say about a restaurant (the rolling summary built from analysed reviews). Public; shows nothing on errors. */
export default function ReviewSummaryCard({ restaurantId }: { restaurantId: string }) {
  const summary = useQuery({
    queryKey: ['review-summary', restaurantId],
    queryFn: () => fetchReviewSummary(restaurantId),
    retry: false,
  });

  if (!summary.data) {
    return null;
  }
  const data = summary.data;
  if (data.reviewCount === 0) {
    return <p className="mb-3 text-sm text-stone-500">No reviews yet.</p>;
  }
  const aspects = Object.entries(data.aspects).filter(([, counts]) => counts.positive + counts.negative > 0);
  return (
    <section aria-label="Reviews" className="mb-4 rounded border border-stone-200 bg-white p-3">
      <h2 className="font-semibold">
        <span aria-label={`Average rating ${Number(data.avgRating).toFixed(1)} out of 5`}>★ {Number(data.avgRating).toFixed(1)}</span>{' '}
        <span className="text-sm font-normal text-stone-600">
          ({data.reviewCount} {data.reviewCount === 1 ? 'review' : 'reviews'})
        </span>
      </h2>
      <p className="mt-1 text-sm">{data.summary}</p>
      {aspects.length > 0 && (
        <ul aria-label="Topics" className="mt-2 flex flex-wrap gap-2 text-xs">
          {aspects.map(([name, counts]) => (
            <li key={name} className="rounded bg-stone-100 px-2 py-0.5">
              {name}: {counts.positive} positive, {counts.negative} negative
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
