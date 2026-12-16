import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { fetchOrders } from '../api/endpoints';
import ErrorMessage from '../components/ErrorMessage';
import { formatMoney, formatTime, statusLabel } from '../components/format';
import Pager from '../components/Pager';

export default function OrdersPage() {
  const [page, setPage] = useState(0);
  const orders = useQuery({ queryKey: ['orders', page], queryFn: () => fetchOrders(page) });

  return (
    <div>
      <h1 className="mb-4 text-2xl font-bold">Your orders</h1>
      {orders.isPending && <p className="text-stone-500">Loading orders…</p>}
      <ErrorMessage error={orders.error} />
      {orders.data && orders.data.content.length === 0 && <p className="text-stone-500">No orders yet.</p>}
      <ul className="space-y-2">
        {orders.data?.content.map((order) => (
          <li key={order.orderId}>
            <Link
              to={`/orders/${order.orderId}`}
              className="flex items-center justify-between rounded border border-stone-200 bg-white p-3 hover:border-orange-300"
            >
              <div>
                <p className="font-medium">{order.restaurantName}</p>
                <p className="text-sm text-stone-500">{formatTime(order.createdAt)}</p>
              </div>
              <div className="text-right">
                <p className="text-sm">{statusLabel(order.status)}</p>
                <p className="text-sm text-stone-600">{formatMoney(order.totalAmount, order.currency)}</p>
              </div>
            </Link>
          </li>
        ))}
      </ul>
      {orders.data && <Pager page={page} totalPages={orders.data.totalPages} onChange={setPage} />}
    </div>
  );
}
