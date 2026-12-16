import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type FormEvent } from 'react';
import { submitReview } from '../../api/endpoints';
import ErrorMessage from '../ErrorMessage';

const MAX_LENGTH = 1000; // the same limit as the server

/** Rate a delivered order. The server answers 202: the review is analysed a moment later and then shows up in the summary. */
export default function ReviewForm({ orderId, restaurantId }: { orderId: string; restaurantId: string }) {
  const queryClient = useQueryClient();
  const [rating, setRating] = useState(0);
  const [text, setText] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const textId = useId();

  const review = useMutation({
    mutationFn: submitReview,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['review-summary', restaurantId] }),
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (rating === 0) {
      setProblem('Please choose a rating from 1 to 5 stars.');
      return;
    }
    if (!text.trim()) {
      setProblem('Please write a few words about your order.');
      return;
    }
    setProblem(null);
    review.mutate({ orderId, rating, text: text.trim() });
  }

  if (review.isSuccess) {
    return (
      <p role="status" className="rounded border border-green-200 bg-green-50 p-3 text-sm text-green-900">
        Thank you! Your review was received and will appear in the restaurant's summary shortly.
      </p>
    );
  }

  return (
    <form onSubmit={onSubmit} aria-label="Rate your order" className="space-y-2 rounded border border-stone-200 bg-white p-4">
      <h2 className="font-semibold">Rate your order</h2>
      <fieldset>
        <legend className="sr-only">Your rating</legend>
        <div className="flex gap-3">
          {[1, 2, 3, 4, 5].map((value) => (
            <label key={value} className="flex items-center gap-1 text-sm">
              <input
                type="radio"
                name="rating"
                value={value}
                checked={rating === value}
                onChange={() => setRating(value)}
                aria-label={`${value} ${value === 1 ? 'star' : 'stars'}`}
              />
              {value} ★
            </label>
          ))}
        </div>
      </fieldset>
      <div>
        <label htmlFor={textId} className="block text-sm">
          Your review
        </label>
        <textarea
          id={textId}
          rows={3}
          maxLength={MAX_LENGTH}
          className="w-full rounded border border-stone-300 px-2 py-1"
          value={text}
          onChange={(e) => setText(e.target.value)}
        />
        <p className="text-xs text-stone-500">
          {text.length}/{MAX_LENGTH}
        </p>
      </div>
      {problem && (
        <p role="alert" className="text-sm text-red-700">
          {problem}
        </p>
      )}
      <ErrorMessage error={review.error} />
      <button
        type="submit"
        disabled={review.isPending}
        className="rounded bg-orange-600 px-4 py-2 text-white hover:bg-orange-700 disabled:opacity-50"
      >
        {review.isPending ? 'Sending…' : 'Send review'}
      </button>
    </form>
  );
}
