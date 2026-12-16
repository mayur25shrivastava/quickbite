// Shapes of the JSON the gateway returns. They mirror the Java DTOs of the services.

export interface TokenResponse {
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  expiresInSeconds: number;
}

export interface User {
  id: string;
  email: string;
  roles: string[];
  createdAt: string;
}

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface Restaurant {
  id: string;
  name: string;
  cuisine: string | null;
  address: string;
  open: boolean;
  ratingAvg: number | null;
  ratingCount: number;
}

export interface MenuItem {
  id: string;
  restaurantId: string;
  name: string;
  description: string | null;
  price: number;
  category: string | null;
  available: boolean;
}

export interface OrderItem {
  itemId: string;
  name: string;
  qty: number;
  unitPrice: number;
}

export interface PlaceOrderRequest {
  restaurantId: string;
  items: { itemId: string; qty: number }[];
  deliveryAddress: string;
  paymentMethod?: string;
}

/** What POST /api/orders returns (the write model). */
export interface PlacedOrder {
  id: string;
  status: OrderStatus;
  restaurantId: string;
  restaurantName: string;
  items: OrderItem[];
  totalAmount: number;
  currency: string;
  deliveryAddress: string;
  createdAt: string;
}

export type OrderStatus =
  | 'PENDING'
  | 'CONFIRMED'
  | 'ASSIGNED'
  | 'PICKED_UP'
  | 'DELIVERED'
  | 'CANCELLED'
  | 'REJECTED';

export interface TimelineEntry {
  status: OrderStatus;
  at: string;
  reason: string | null;
}

/** What GET /api/orders and GET /api/orders/{id} return (the read model, may lag by a moment). */
export interface OrderView {
  orderId: string;
  status: OrderStatus;
  restaurantId: string;
  restaurantName: string;
  items: OrderItem[];
  totalAmount: number;
  currency: string;
  deliveryAddress: string;
  timeline: TimelineEntry[];
  eta: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface NotificationItem {
  id: string;
  orderId: string;
  type: string;
  channel: 'EMAIL' | 'PUSH';
  title: string;
  body: string;
  status: string;
  createdAt: string;
}

// ---- live tracking (SSE) ----

export type TrackingStage = 'TO_RESTAURANT' | 'TO_CUSTOMER';

/** Event "snapshot" and GET /api/tracking/orders/{id}. Position fields are null until the first ping. */
export interface TrackingSnapshot {
  orderId: string;
  status: 'UNASSIGNED' | 'ASSIGNED' | 'PICKED_UP' | 'DELIVERED';
  courierId: string | null;
  stage: TrackingStage | null;
  lat: number | null;
  lng: number | null;
  progress: number | null;
  updatedAt: string | null;
}

/** Event "location". */
export interface LocationUpdate {
  orderId: string;
  courierId: string;
  stage: TrackingStage;
  lat: number;
  lng: number;
  progress: number;
  recordedAt: string;
}

/** Event "status". */
export interface StatusUpdate {
  orderId: string;
  status: 'ASSIGNED' | 'PICKED_UP' | 'DELIVERED';
  at: string;
}

// ---- AI service (Phases 8-9c) ----

export interface Citation {
  index: number;
  sourceType: string;
  sourceId: string;
  title: string;
}

/** POST /api/ai/chat. {@code answer} is plain text: render it as text, never as HTML. */
export interface ChatReply {
  answer: string;
  citations: Citation[];
  /** The language model was unavailable: the answer is just the closest fact. */
  degraded: boolean;
  cached: boolean;
  promptVersion: number | null;
}

export interface RecommendedItem {
  itemId: string;
  name: string;
  restaurantId: string;
  restaurantName: string;
  cuisine: string | null;
  category: string | null;
  price: number;
  reason: string;
}

/** LLM = reranked by the model, RULES = deterministic order, POPULAR = new customer (no history yet). */
export interface Recommendations {
  source: 'LLM' | 'RULES' | 'POPULAR';
  items: RecommendedItem[];
}

export interface AspectCounts {
  positive: number;
  neutral: number;
  negative: number;
}

export interface ReviewSummary {
  restaurantId: string;
  reviewCount: number;
  avgRating: number;
  positive: number;
  neutral: number;
  negative: number;
  aspects: Record<string, AspectCounts>;
  summary: string;
  updatedAt: string | null;
}

export interface ReviewRequest {
  orderId: string;
  rating: number;
  text: string;
}

/** 202 answer: the review is stored; the analysis (and so the summary) follows a moment later. */
export interface ReviewReceipt {
  id: string;
  orderId: string;
  restaurantId: string;
  rating: number;
  status: 'PENDING';
}

export type TicketStatus = 'OPEN' | 'AUTO_REPLIED' | 'HANDED_OFF' | 'CLOSED';

export interface Ticket {
  id: string;
  userId: string;
  orderId: string | null;
  text: string;
  status: TicketStatus;
  category: string | null;
  priority: string | null;
  handoffReason: string | null;
  autoReply: string | null;
  confidence: number | null;
  source: string | null;
  resolution: string | null;
  createdAt: string;
  triagedAt: string | null;
  closedAt: string | null;
}
