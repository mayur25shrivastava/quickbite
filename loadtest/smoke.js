// Is the stack alive and are these scripts still right? One user, a few seconds. Run this before anything bigger.
//   k6 run loadtest/smoke.js          (BASE_URL=http://localhost:8080 by default)
import http from 'k6/http';
import { check, sleep } from 'k6';
import { BASE_URL, authHeaders, browse, placeOrder, prepare, tokenFor } from './lib.js';

export const options = {
  vus: 1,
  iterations: 5,
  thresholds: {
    http_req_failed: ['rate==0'],
    checks: ['rate==1'],
  },
};

export function setup() {
  return prepare(1);
}

export default function (data) {
  const token = tokenFor(data);
  browse(data, token);
  const order = placeOrder(data, token);
  if (order.status === 201) {
    const view = http.get(`${BASE_URL}/api/orders/${order.json('id')}`, {
      ...authHeaders(token),
      tags: { name: 'GET /orders/{id}' },
      responseCallback: http.expectedStatuses(200, 404),   // k6 would otherwise count the normal 404 as a failed request
    });
    // The read model is eventually consistent (outbox -> Kafka -> projection): 404 for a moment is normal, 200 is fine.
    check(view, { 'order readable or not yet projected': (r) => r.status === 200 || r.status === 404 });
  }
  sleep(1);
}