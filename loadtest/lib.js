// Shared helpers for the k6 scripts. k6 is not Node: no npm packages, only k6 modules and plain JavaScript.
import http from 'k6/http';
import { check, fail } from 'k6';

export const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
const PASSWORD = 'Password123';
const JSON_HEADERS = { 'Content-Type': 'application/json' };

export function authHeaders(token, extra = {}) {
  return { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}`, ...extra } };
}

function post(path, body, params = {}) {
  return http.post(`${BASE_URL}${path}`, JSON.stringify(body), { headers: JSON_HEADERS, ...params });
}

function registerAndLogin(email, role) {
  post('/api/auth/register', { email, password: PASSWORD, role });   // 409 when it already exists: fine, we log in next
  const res = post('/api/auth/login', { email, password: PASSWORD });
  if (res.status !== 200) fail(`login failed for ${email}: ${res.status} ${res.body}`);
  return res.json('accessToken');
}

// Runs once before the test: one restaurant with a menu that never runs out of stock, and a pool of customers.
// Each virtual user takes a token from the pool, so the per-user rate limits behave like real, separate customers.
export function prepare(customers) {
  const stamp = `${Date.now()}`;
  const owner = registerAndLogin(`k6-owner-${stamp}@example.com`, 'RESTAURANT_OWNER');
  const restaurant = post('/api/catalog/restaurants', { name: `Load Test Diner ${stamp}`, cuisine: 'loadtest', address: '1 Test Street' }, authHeaders(owner));
  if (restaurant.status !== 201) fail(`could not create the restaurant: ${restaurant.status} ${restaurant.body}`);
  const restaurantId = restaurant.json('id');

  const itemIds = [];
  for (const [name, price] of [['Load Burger', '7.50'], ['Load Fries', '3.00'], ['Load Cola', '2.00']]) {
    const item = post(`/api/catalog/restaurants/${restaurantId}/menu-items`, { name, price, category: 'main', initialStock: 1000000 }, authHeaders(owner));
    if (item.status !== 201) fail(`could not create a menu item: ${item.status} ${item.body}`);
    itemIds.push(item.json('id'));
  }

  const tokens = [];
  for (let i = 0; i < customers; i++) tokens.push(registerAndLogin(`k6-customer-${stamp}-${i}@example.com`, 'CUSTOMER'));
  return { restaurantId, itemIds, tokens };
}

export function tokenFor(data) {
  return data.tokens[(__VU - 1) % data.tokens.length];
}

export function randomUuid() {
  // k6 has crypto.randomUUID? Not in every version: build one from Math.random, good enough for an idempotency key.
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });
}

export function browse(data, token) {
  const list = http.get(`${BASE_URL}/api/catalog/restaurants?size=12`, { tags: { name: 'GET /restaurants' } });
  check(list, { 'restaurants 200': (r) => r.status === 200 });
  const menu = http.get(`${BASE_URL}/api/catalog/restaurants/${data.restaurantId}/menu`, { tags: { name: 'GET /menu' } });
  check(menu, { 'menu 200': (r) => r.status === 200 });
  const search = http.get(`${BASE_URL}/api/search?q=burger&mode=hybrid&restaurantId=${data.restaurantId}`, { tags: { name: 'GET /search' } });
  check(search, { 'search 200': (r) => r.status === 200 });
}

export function placeOrder(data, token) {
  const item = data.itemIds[Math.floor(Math.random() * data.itemIds.length)];
  const body = JSON.stringify({ restaurantId: data.restaurantId, items: [{ itemId: item, qty: 1 }], deliveryAddress: '12 Lake Road' });
  const params = authHeaders(token, { 'Idempotency-Key': randomUuid() });
  params.tags = { name: 'POST /orders' };            // lets a threshold look at order creation only
  const res = http.post(`${BASE_URL}/api/orders`, body, params);
  check(res, { 'order created (201)': (r) => r.status === 201 });
  return res;
}
