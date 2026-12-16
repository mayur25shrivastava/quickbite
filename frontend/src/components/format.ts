/** Money for display. The API sends plain numbers; the currency is INR in this project. */
export function formatMoney(amount: number, currency = 'INR'): string {
  return new Intl.NumberFormat('en-IN', { style: 'currency', currency }).format(amount);
}

export function formatTime(iso: string | null | undefined): string {
  if (!iso) {
    return '';
  }
  return new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' });
}

const STATUS_LABELS: Record<string, string> = {
  PENDING: 'Placing your order',
  CONFIRMED: 'Confirmed by the restaurant',
  ASSIGNED: 'Courier assigned',
  PICKED_UP: 'On the way',
  DELIVERED: 'Delivered',
  CANCELLED: 'Cancelled',
  REJECTED: 'Could not be placed',
};

export function statusLabel(status: string): string {
  return STATUS_LABELS[status] ?? status;
}

/** Statuses after which nothing changes any more. */
export function isFinalStatus(status: string): boolean {
  return status === 'DELIVERED' || status === 'CANCELLED' || status === 'REJECTED';
}

/** Statuses in which a courier is working on the order, so live tracking makes sense. */
export function isTrackable(status: string): boolean {
  return status === 'ASSIGNED' || status === 'PICKED_UP' || status === 'DELIVERED';
}
