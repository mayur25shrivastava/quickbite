// Write path: placing orders (idempotency check, catalog price lookup, outbox row, 201). The saga that follows runs
// asynchronously and is NOT part of the response time; watch Kafka lag and the order statuses in Grafana during the run.
//   k6 run loadtest/order.js
//   k6 run -e RATE=30 -e DURATION=3m -e USERS=50 loadtest/order.js
import { placeOrder, prepare, tokenFor } from './lib.js';

const RATE = Number(__ENV.RATE || 10);              // orders per second
const DURATION = __ENV.DURATION || '1m';
const USERS = Number(__ENV.USERS || 20);

export const options = {
  scenarios: {
    orders: {
      executor: 'ramping-arrival-rate',
      startRate: 1,
      timeUnit: '1s',
      stages: [
        { target: RATE, duration: '20s' },          // ramp up
        { target: RATE, duration: DURATION },       // hold
        { target: 0, duration: '10s' },             // ramp down
      ],
      preAllocatedVUs: Math.max(20, RATE * 2),
            maxVUs: Math.max(200, RATE * 8),
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{name:POST /orders}': ['p(95)<800', 'p(99)<1500'],
    checks: ['rate>0.99'],
    dropped_iterations: ['count==0'],
  },
};

export function setup() {
  return prepare(USERS);
}

export default function (data) {
  placeOrder(data, tokenFor(data));
}
