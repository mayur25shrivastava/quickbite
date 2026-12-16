// A tiny stand-in for the API gateway, so the UI can be tried without the Java services:
//   npm run mock            (listens on :8080, the gateway's port)
//   npm run dev             (the UI, :5173)
// Any email/password works. An order walks through CONFIRMED -> ASSIGNED -> PICKED_UP -> DELIVERED by itself and the
// courier position is streamed over SSE, the same way the real tracking endpoint does.
import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';

const PORT = Number(process.env.PORT ?? 8080);
const ORIGIN = process.env.CORS_ALLOWED_ORIGINS ?? 'http://localhost:5173';

const user = { id: 'u-1', email: 'demo@example.com', roles: ['CUSTOMER'], createdAt: new Date().toISOString() };
const tokens = () => ({ accessToken: randomUUID(), refreshToken: randomUUID(), tokenType: 'Bearer', expiresInSeconds: 900 });
const restaurants = [
  { id: 'r-1', name: 'Napoli Corner', cuisine: 'italian', address: '1 Lake Road', open: true, ratingAvg: 4.6, ratingCount: 120 },
  { id: 'r-2', name: 'Thai Garden', cuisine: 'thai', address: '2 Palm Street', open: true, ratingAvg: 4.2, ratingCount: 80 },
  { id: 'r-3', name: 'Closed Cafe', cuisine: 'cafe', address: '3 Hill Road', open: false, ratingAvg: null, ratingCount: 0 },
];
const menus = {
  'r-1': [
    { id: 'i-1', restaurantId: 'r-1', name: 'Margherita', description: 'Tomato and basil', price: 249, category: 'pizza', available: true },
    { id: 'i-2', restaurantId: 'r-1', name: 'Cola', description: null, price: 40, category: 'drinks', available: true },
  ],
  'r-2': [{ id: 'i-3', restaurantId: 'r-2', name: 'Pad Thai', description: 'Noodles', price: 299, category: 'main', available: true }],
  'r-3': [],
};
const orders = new Map();
const notifications = [];
const streams = new Map(); // orderId -> Set of responses

const page = (content) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1 });
const entry = (status, reason = null) => ({ status, at: new Date().toISOString(), reason });

function setStatus(order, status) {
  order.status = status;
  order.timeline.push(entry(status));
  order.updatedAt = new Date().toISOString();
  notifications.unshift({ id: randomUUID(), orderId: order.orderId, type: status, channel: 'PUSH', title: `Order ${status.toLowerCase().replace('_', ' ')}`, body: `Your order from ${order.restaurantName} is now ${status}.`, status: 'SENT', createdAt: new Date().toISOString() });
}

function send(orderId, name, data) {
  for (const res of streams.get(orderId) ?? []) res.write(`event: ${name}\ndata: ${JSON.stringify(data)}\n\n`);
}

function simulate(order) {
  const from = { lat: 22.70, lng: 75.84 }, shop = { lat: 22.72, lng: 75.86 }, home = { lat: 22.74, lng: 75.83 };
  const lerp = (a, b, t) => ({ lat: a.lat + (b.lat - a.lat) * t, lng: a.lng + (b.lng - a.lng) * t });
  const steps = 8;
  let step = 0, stage = 'TO_RESTAURANT';
  setTimeout(() => setStatus(order, 'CONFIRMED'), 1000);
  setTimeout(() => { setStatus(order, 'ASSIGNED'); send(order.orderId, 'status', { orderId: order.orderId, status: 'ASSIGNED', at: new Date().toISOString() }); }, 2500);
  const timer = setInterval(() => {
    if (order.status !== 'ASSIGNED' && order.status !== 'PICKED_UP') return;
    step++;
    const progress = Math.min(step / steps, 1);
    const pos = stage === 'TO_RESTAURANT' ? lerp(from, shop, progress) : lerp(shop, home, progress);
    order.last = { ...pos, stage, progress, recordedAt: new Date().toISOString() };
    send(order.orderId, 'location', { orderId: order.orderId, courierId: 'c-1', ...order.last });
    if (step < steps) return;
    step = 0;
    if (stage === 'TO_RESTAURANT') {
      stage = 'TO_CUSTOMER';
      setStatus(order, 'PICKED_UP');
      send(order.orderId, 'status', { orderId: order.orderId, status: 'PICKED_UP', at: new Date().toISOString() });
    } else {
      clearInterval(timer);
      setStatus(order, 'DELIVERED');
      send(order.orderId, 'status', { orderId: order.orderId, status: 'DELIVERED', at: new Date().toISOString() });
      for (const res of streams.get(order.orderId) ?? []) res.end();
      streams.delete(order.orderId);
    }
  }, 1000);
}

const body = (req) => new Promise((resolve) => {
  let data = '';
  req.on('data', (chunk) => (data += chunk));
  req.on('end', () => resolve(data ? JSON.parse(data) : {}));
});

const reviews = [];
const tickets = [];

createServer(async (req, res) => {
  const url = new URL(req.url, `http://localhost:${PORT}`);
  const json = (status, value) => { res.writeHead(status, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(value)); };
  res.setHeader('Access-Control-Allow-Origin', ORIGIN);
  res.setHeader('Access-Control-Allow-Headers', '*');
  res.setHeader('Access-Control-Allow-Methods', 'GET,POST,PUT,DELETE,OPTIONS');
  if (req.method === 'OPTIONS') { res.writeHead(204); return res.end(); }

  const p = url.pathname;
  let m;
  if (p === '/api/auth/login' || p === '/api/auth/refresh') return json(200, tokens());
  if (p === '/api/auth/register') return json(201, user);
  if (p === '/api/auth/me') return json(200, user);
  if (p === '/api/catalog/restaurants') {
    const q = url.searchParams.get('q')?.toLowerCase();
    return json(200, page(restaurants.filter((r) => !q || r.name.toLowerCase().includes(q))));
  }
  if ((m = p.match(/^\/api\/catalog\/restaurants\/([^/]+)\/menu$/))) return json(200, menus[m[1]] ?? []);
  if ((m = p.match(/^\/api\/catalog\/restaurants\/([^/]+)$/))) {
    const r = restaurants.find((x) => x.id === m[1]);
    return r ? json(200, r) : json(404, { detail: 'Restaurant not found' });
  }
  if (p === '/api/orders' && req.method === 'POST') {
    const request = await body(req);
    const restaurant = restaurants.find((r) => r.id === request.restaurantId);
    const items = request.items.map((line) => { const item = menus[request.restaurantId].find((i) => i.id === line.itemId); return { itemId: item.id, name: item.name, qty: line.qty, unitPrice: item.price }; });
    const order = { orderId: randomUUID(), status: 'PENDING', restaurantId: restaurant.id, restaurantName: restaurant.name, items, totalAmount: items.reduce((s, i) => s + i.qty * i.unitPrice, 0), currency: 'INR', deliveryAddress: request.deliveryAddress, timeline: [entry('PENDING')], eta: new Date(Date.now() + 20 * 60000).toISOString(), createdAt: new Date().toISOString(), updatedAt: new Date().toISOString() };
    orders.set(order.orderId, order);
    simulate(order);
    return json(201, { id: order.orderId, status: 'PENDING', restaurantId: order.restaurantId, restaurantName: order.restaurantName, items, totalAmount: order.totalAmount, currency: 'INR', deliveryAddress: order.deliveryAddress, createdAt: order.createdAt });
  }
  if (p === '/api/orders') return json(200, page([...orders.values()].reverse()));
  if ((m = p.match(/^\/api\/orders\/([^/]+)\/cancel$/))) {
    const order = orders.get(m[1]);
    if (order && ['PENDING', 'CONFIRMED'].includes(order.status)) setStatus(order, 'CANCELLED');
    return json(200, { id: m[1], status: order?.status });
  }
  if ((m = p.match(/^\/api\/orders\/([^/]+)$/))) return orders.has(m[1]) ? json(200, orders.get(m[1])) : json(404, { detail: 'Order not found' });
  if (p === '/api/notifications') return json(200, page(notifications));
  if ((m = p.match(/^\/api\/tracking\/orders\/([^/]+)\/stream$/))) {
    const order = orders.get(m[1]);
    if (!order) return json(404, { detail: 'No tracking' });
    res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache' });
    const snapshot = { orderId: order.orderId, status: order.status === 'ASSIGNED' || order.status === 'PICKED_UP' || order.status === 'DELIVERED' ? order.status : 'UNASSIGNED', courierId: 'c-1', stage: order.last?.stage ?? null, lat: order.last?.lat ?? null, lng: order.last?.lng ?? null, progress: order.last?.progress ?? null, updatedAt: order.last?.recordedAt ?? null };
    res.write(`event: snapshot\ndata: ${JSON.stringify(snapshot)}\n\n`);
    if (order.status === 'DELIVERED') return res.end();
    streams.set(order.orderId, (streams.get(order.orderId) ?? new Set()).add(res));
    req.on('close', () => streams.get(order.orderId)?.delete(res));
    return;
  }
  // ---- AI endpoints (Phase 10) ----
  if (p === '/api/ai/chat' && req.method === 'POST') {
    const { message } = await body(req);
    const hit = Object.values(menus).flat().find((i) => message.toLowerCase().includes(i.name.toLowerCase()));
    return json(200, hit
      ? { answer: `${hit.name} costs ${hit.price}. [1]`, citations: [{ index: 1, sourceType: 'menu', sourceId: hit.id, title: hit.name }], degraded: false, cached: false, promptVersion: 1 }
      : { answer: 'I could not find that on the menus.', citations: [], degraded: false, cached: false, promptVersion: 1 });
  }
  if (p === '/api/ai/recommendations') {
    const items = Object.entries(menus).flatMap(([rid, list]) => list.slice(0, 2).map((i) => { const r = restaurants.find((x) => x.id === rid); return { itemId: i.id, name: i.name, restaurantId: rid, restaurantName: r.name, cuisine: r.cuisine, category: i.category ?? 'main', price: i.price, reason: 'Popular with other customers' }; }));
    return json(200, { source: 'POPULAR', items: items.slice(0, Number(url.searchParams.get('limit') ?? 5)) });
  }
  if ((m = p.match(/^\/api\/ai\/restaurants\/([^/]+)\/review-summary$/))) {
    const list = reviews.filter((r) => r.restaurantId === m[1]);
    const avg = list.length ? list.reduce((s, r) => s + r.rating, 0) / list.length : 0;
    return json(200, { restaurantId: m[1], reviewCount: list.length, avgRating: avg, positive: list.filter((r) => r.rating >= 4).length, neutral: list.filter((r) => r.rating === 3).length, negative: list.filter((r) => r.rating <= 2).length, aspects: {}, summary: list.length ? `${avg.toFixed(1)}/5 from ${list.length} reviews.` : '', updatedAt: new Date().toISOString() });
  }
  if (p === '/api/ai/reviews' && req.method === 'POST') {
    const r = await body(req);
    reviews.push({ restaurantId: orders.get(r.orderId)?.restaurantId ?? restaurants[0].id, rating: r.rating });
    return json(202, { id: randomUUID(), orderId: r.orderId, rating: r.rating, status: 'PENDING' });
  }
  if (p === '/api/ai/tickets' && req.method === 'POST') {
    const r = await body(req);
    const t = { id: randomUUID(), userId: user.id, orderId: r.orderId ?? null, text: r.text, status: 'OPEN', category: null, priority: null, handoffReason: null, autoReply: null, confidence: null, source: null, resolution: null, createdAt: new Date().toISOString(), triagedAt: null, closedAt: null };
    tickets.unshift(t);
    setTimeout(() => {   // "triage" after two seconds: sensitive words go to a person, the rest get an answer
      const sensitive = /fraud|stolen|unsafe|allerg|sick/i.test(r.text);
      Object.assign(t, sensitive ? { status: 'HANDED_OFF', handoffReason: 'SENSITIVE' } : { status: 'AUTO_REPLIED', autoReply: 'You can follow your order live on the order page.' }, { triagedAt: new Date().toISOString() });
    }, 2000);
    return json(202, t);
  }
  if (p === '/api/ai/tickets/mine') return json(200, tickets);
  json(404, { detail: `No mock for ${req.method} ${p}` });
}).listen(PORT, () => console.log(`Mock gateway on http://localhost:${PORT} (CORS origin ${ORIGIN})`));
