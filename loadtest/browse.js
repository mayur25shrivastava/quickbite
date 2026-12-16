// Read-heavy traffic: the restaurant list, a menu and a search. Catalog is cached in Redis, search hits PostgreSQL.
//   k6 run loadtest/browse.js
//   k6 run -e RATE=200 -e DURATION=2m loadtest/browse.js
import { browse, prepare } from './lib.js';

const RATE = Number(__ENV.RATE || 50);              // browse iterations per second (each is 3 requests)
const DURATION = __ENV.DURATION || '1m';

export const options = {
  scenarios: {
    browse: {
      executor: 'constant-arrival-rate',            // open model: new users keep arriving even when the system slows down
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: Math.max(50, RATE * 2),   // headroom, so a short stall does not cost iterations while k6 starts extra users
      maxVUs: Math.max(200, RATE * 8),
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{name:GET /restaurants}': ['p(95)<300'],
    'http_req_duration{name:GET /menu}': ['p(95)<300'],
    'http_req_duration{name:GET /search}': ['p(95)<600'],
    checks: ['rate>0.99'],
    dropped_iterations: ['count==0'],               // the generator itself could not keep the arrival rate: the number is not trustworthy
  },
};

export function setup() {
  return prepare(1);
}

export default function (data) {
  browse(data, data.tokens[0]);
}
