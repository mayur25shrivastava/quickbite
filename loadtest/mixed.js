// A realistic mix at the same time: many browsers, some buyers, a few people asking the chatbot.
//   k6 run loadtest/mixed.js
//   k6 run -e SCALE=3 -e DURATION=5m loadtest/mixed.js        # SCALE multiplies every rate
// The chatbot is limited to 10 questions per user per minute (ai.limits.chat-per-minute), so the chat scenario uses a
// pool of users and counts a 429 as an expected answer, not as a failure.
import http from 'k6/http';
import { check } from 'k6';
import { BASE_URL, authHeaders, browse, placeOrder, prepare, tokenFor } from './lib.js';

const SCALE = Number(__ENV.SCALE || 1);
const DURATION = __ENV.DURATION || '2m';
const USERS = Number(__ENV.USERS || 30);

function arrival(rate, vus) {
  return { executor: 'constant-arrival-rate', rate: Math.max(1, Math.round(rate * SCALE)), timeUnit: '1s', duration: DURATION, preAllocatedVUs: vus, maxVUs: vus * 5 };
}

export const options = {
  scenarios: {
    browse: { ...arrival(40, 20), exec: 'browseFlow' },
    order: { ...arrival(5, 10), exec: 'orderFlow' },
    chat: { ...arrival(1, 5), exec: 'chatFlow' },
  },
  thresholds: {
    'http_req_failed{scenario:browse}': ['rate<0.01'],
    'http_req_failed{scenario:order}': ['rate<0.01'],
    'http_req_duration{name:GET /restaurants}': ['p(95)<300'],
    'http_req_duration{name:POST /orders}': ['p(95)<800'],
    'http_req_duration{name:POST /ai/chat}': ['p(95)<3000'],     // the mock model is fast; a real model is slower: raise this
    dropped_iterations: ['count==0'],
  },
};

export function setup() {
  return prepare(USERS);
}

export function browseFlow(data) { browse(data, tokenFor(data)); }
export function orderFlow(data) { placeOrder(data, tokenFor(data)); }

export function chatFlow(data) {
  const res = http.post(`${BASE_URL}/api/ai/chat`, JSON.stringify({ message: 'Is the Load Burger available?' }),
    { ...authHeaders(tokenFor(data)), tags: { name: 'POST /ai/chat' }, responseCallback: http.expectedStatuses(200, 429) });
  check(res, { 'chat answered or rate limited': (r) => r.status === 200 || r.status === 429 });
}
