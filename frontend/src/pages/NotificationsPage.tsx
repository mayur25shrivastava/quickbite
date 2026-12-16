import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { fetchNotifications } from '../api/endpoints';
import ErrorMessage from '../components/ErrorMessage';
import { formatTime } from '../components/format';
import Pager from '../components/Pager';

export default function NotificationsPage() {
  const [page, setPage] = useState(0);
  const notifications = useQuery({
    queryKey: ['notifications', page],
    queryFn: () => fetchNotifications(page),
    refetchInterval: 10_000, // new messages show up without a reload
  });

  return (
    <div>
      <h1 className="mb-4 text-2xl font-bold">Notifications</h1>
      {notifications.isPending && <p className="text-stone-500">Loading notifications…</p>}
      <ErrorMessage error={notifications.error} />
      {notifications.data && notifications.data.content.length === 0 && (
        <p className="text-stone-500">Nothing here yet. Place an order and the updates will show up.</p>
      )}
      <ul className="space-y-2">
        {notifications.data?.content.map((n) => (
          <li key={n.id} className="rounded border border-stone-200 bg-white p-3">
            <div className="flex items-center justify-between gap-2">
              <p className="font-medium">{n.title}</p>
              <span className="rounded bg-stone-100 px-2 py-0.5 text-xs">{n.channel === 'EMAIL' ? 'Email' : 'Push'}</span>
            </div>
            <p className="text-sm text-stone-700">{n.body}</p>
            <p className="mt-1 text-xs text-stone-500">
              {formatTime(n.createdAt)} ·{' '}
              <Link to={`/orders/${n.orderId}`} className="text-orange-700 underline">
                View order
              </Link>
            </p>
          </li>
        ))}
      </ul>
      {notifications.data && (
        <Pager page={page} totalPages={notifications.data.totalPages} onChange={setPage} />
      )}
    </div>
  );
}
