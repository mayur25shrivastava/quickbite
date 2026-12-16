import { request } from './client';
import type {
  ChatReply,
  MenuItem,
  NotificationItem,
  OrderView,
  Page,
  PlaceOrderRequest,
  PlacedOrder,
  Recommendations,
  Restaurant,
  ReviewReceipt,
  ReviewRequest,
  ReviewSummary,
  Ticket,
  TokenResponse,
  TrackingSnapshot,
  User,
} from './types';

// ---- auth ----
export const login = (email: string, password: string) =>
  request<TokenResponse>('/api/auth/login', { method: 'POST', body: { email, password }, auth: false });

export const register = (email: string, password: string) =>
  request<User>('/api/auth/register', { method: 'POST', body: { email, password }, auth: false });

export const fetchMe = () => request<User>('/api/auth/me');

// ---- catalog (public reads) ----
export const fetchRestaurants = (query: string, page: number) => {
  const params = new URLSearchParams({ page: String(page), size: '12' });
  if (query.trim()) {
    params.set('q', query.trim());
  }
  return request<Page<Restaurant>>(`/api/catalog/restaurants?${params}`, { auth: false });
};

export const fetchRestaurant = (id: string) =>
  request<Restaurant>(`/api/catalog/restaurants/${id}`, { auth: false });

export const fetchMenu = (restaurantId: string) =>
  request<MenuItem[]>(`/api/catalog/restaurants/${restaurantId}/menu`, { auth: false });

// ---- orders ----

/**
 * The Idempotency-Key makes the call safe to repeat: if the answer is lost (timeout, double click), sending the SAME
 * key again returns the same order instead of creating a second one.
 */
export const placeOrder = (body: PlaceOrderRequest, idempotencyKey: string) =>
  request<PlacedOrder>('/api/orders', { method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey } });

export const fetchOrders = (page: number) => request<Page<OrderView>>(`/api/orders?page=${page}&size=10`);

export const fetchOrder = (id: string) => request<OrderView>(`/api/orders/${id}`);

export const cancelOrder = (id: string, reason?: string) =>
  request<PlacedOrder>(`/api/orders/${id}/cancel`, { method: 'POST', body: reason ? { reason } : {} });

// ---- notifications and tracking ----
export const fetchNotifications = (page: number) =>
  request<Page<NotificationItem>>(`/api/notifications?page=${page}&size=20`);

export const fetchTracking = (orderId: string) => request<TrackingSnapshot>(`/api/tracking/orders/${orderId}`);

// ---- AI service ----
export const sendChat = (message: string) => request<ChatReply>('/api/ai/chat', { method: 'POST', body: { message } });

export const fetchRecommendations = (limit = 5) => request<Recommendations>(`/api/ai/recommendations?limit=${limit}`);

/** Public, like the menu it belongs to. */
export const fetchReviewSummary = (restaurantId: string) =>
  request<ReviewSummary>(`/api/ai/restaurants/${restaurantId}/review-summary`, { auth: false });

export const submitReview = (body: ReviewRequest) => request<ReviewReceipt>('/api/ai/reviews', { method: 'POST', body });

export const createTicket = (body: { text: string; orderId?: string }) =>
  request<Ticket>('/api/ai/tickets', { method: 'POST', body });

export const fetchMyTickets = () => request<Ticket[]>('/api/ai/tickets/mine');
