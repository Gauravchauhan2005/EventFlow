import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.ORDER_API_URL || 'http://localhost:8081';

const createdCount = new Counter('created_first');
const replayedOrConflict = new Counter('replayed_or_conflict');

export const options = {
  scenarios: {
    duplicate_key_race: {
      executor: 'per-vu-iterations',
      vus: 20,
      iterations: 1,
      maxDuration: '20s',
    },
  },
};

// Runs ONCE globally before VUs start so every VU truly shares the exact same key.
export function setup() {
  return { sharedKey: __ENV.SHARED_KEY || `idem-race-${Date.now()}` };
}

export default function (data) {
  const res = http.post(
    `${BASE_URL}/api/v1/orders`,
    JSON.stringify({
      customerId: 'cust-idem-race',
      items: [{ sku: 'SKU-KB-002', quantity: 1 }],
    }),
    {
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': data.sharedKey,
      },
      timeout: '10s',
    }
  );

  const replayed =
    res.headers['X-Idempotency-Replayed'] === 'true' ||
    res.headers['x-idempotency-replayed'] === 'true';
  if (res.status === 201 && !replayed) {
    createdCount.add(1);
  } else if (res.status === 201 || res.status === 409) {
    replayedOrConflict.add(1);
  }

  check(res, {
    'status is 201 or 409': (r) => r.status === 201 || r.status === 409,
  });
}
