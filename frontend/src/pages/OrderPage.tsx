import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ApiError } from '../api/client';
import { cancelOrder, fetchOrder } from '../api/endpoints';
import ReviewForm from '../components/ai/ReviewForm';
import ErrorMessage from '../components/ErrorMessage';
import { formatMoney, formatTime, isFinalStatus, isTrackable, statusLabel } from '../components/format';
import TrackingPanel from '../components/TrackingPanel';
import { useOrderTracking } from '../hooks/useOrderTracking';

export default function OrderPage() {
  const { id = '' } = useParams();
  const queryClient = useQueryClient();

  const order = useQuery({
    queryKey: ['order', id],
    queryFn: () => fetchOrder(id),
    // The read model is filled from events, so a brand-new order may be "not found" for a moment.
    retry: (failures, error) => error instanceof ApiError && error.status === 404 && failures < 10,
    retryDelay: 1000,
    // Poll until the order reaches a final status; the live stream covers courier movement.
    refetchInterval: (query) => (isFinalStatus(query.state.data?.status ?? '') ? false : 3000),
  });

  const status = order.data?.status ?? '';
  const tracking = useOrderTracking(id, isTrackable(status));

  // The stream is faster than the polling: when it reports a new status, refresh the order right away.
  const streamStatus = tracking.state.status;
  useEffect(() => {
    if (streamStatus) {
      void queryClient.invalidateQueries({ queryKey: ['order', id] });
    }
  }, [streamStatus, id, queryClient]);

  const cancel = useMutation({
    mutationFn: () => cancelOrder(id, 'Cancelled by the customer'),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['order', id] }),
  });
  const canCancel = status === 'PENDING' || status === 'CONFIRMED';

  return (
    <div>
      <Link to="/orders" className="text-sm text-orange-700 underline">
        ← Your orders
      </Link>
      {order.isPending && <p className="mt-3 text-stone-500">Loading your order…</p>}
      <ErrorMessage error={order.error} />

      {order.data && (
        <div className="mt-3 space-y-4">
          <header>
            <h1 className="text-2xl font-bold">{order.data.restaurantName}</h1>
            <p role="status" className="text-lg text-orange-700">
              {statusLabel(order.data.status)}
            </p>
            {order.data.eta && !isFinalStatus(order.data.status) && (
              <p className="text-sm text-stone-600">Expected by {formatTime(order.data.eta)}</p>
            )}
          </header>

          {isTrackable(order.data.status) && (
            <TrackingPanel state={tracking.state} connection={tracking.connection} />
          )}

          <section aria-label="Items" className="rounded border border-stone-200 bg-white p-4">
            <h2 className="mb-2 font-semibold">Items</h2>
            <ul className="space-y-1 text-sm">
              {order.data.items.map((item) => (
                <li key={item.itemId} className="flex justify-between">
                  <span>
                    {item.qty} × {item.name}
                  </span>
                  <span>{formatMoney(item.unitPrice * item.qty, order.data.currency)}</span>
                </li>
              ))}
            </ul>
            <p className="mt-2 flex justify-between border-t pt-2 font-semibold">
              <span>Total</span>
              <span>{formatMoney(order.data.totalAmount, order.data.currency)}</span>
            </p>
            <p className="mt-2 text-sm text-stone-600">Delivering to {order.data.deliveryAddress}</p>
          </section>

          <section aria-label="Timeline" className="rounded border border-stone-200 bg-white p-4">
            <h2 className="mb-2 font-semibold">Timeline</h2>
            <ol className="space-y-1 text-sm">
              {order.data.timeline.map((entry) => (
                <li key={`${entry.status}-${entry.at}`}>
                  <span className="font-medium">{statusLabel(entry.status)}</span>{' '}
                  <span className="text-stone-500">{formatTime(entry.at)}</span>
                  {entry.reason && <span className="text-stone-600"> — {entry.reason}</span>}
                </li>
              ))}
            </ol>
          </section>

          {order.data.status === 'DELIVERED' && (
            <ReviewForm orderId={order.data.orderId} restaurantId={order.data.restaurantId} />
          )}

          <p className="text-sm">
            <Link to={`/support?orderId=${order.data.orderId}`} className="text-orange-700 underline">
              Need help with this order?
            </Link>
          </p>

          {canCancel && (
            <div>
              <ErrorMessage error={cancel.error} />
              <button
                type="button"
                disabled={cancel.isPending}
                className="rounded border border-red-300 px-4 py-2 text-red-700 hover:bg-red-50 disabled:opacity-50"
                onClick={() => cancel.mutate()}
              >
                {cancel.isPending ? 'Cancelling…' : 'Cancel order'}
              </button>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
