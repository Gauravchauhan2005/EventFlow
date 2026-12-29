import http from 'k6/http';
import { check } from 'k6';
import { Rate, Trend } from 'k6/metrics';

const BASE_URL = __ENV.ORDER_API_URL || 'http://localhost:8081';
const VUS = Number(__ENV.VUS || 50);
const DURATION = __ENV.DURATION || '15s';
const SKU = __ENV.SKU || 'SKU-MOUSE-003';

const errorRate = new Rate('order_errors');
const createLatency = new Trend('order_create_latency', true);

export const options = {
  vus: VUS,
  duration: DURATION,
  thresholds: {
    http_req_duration: ['p(95)<2000'],
    order_errors: ['rate<0.05'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export default function () {
  const uniqueKey = `k6-${VUS}-${__VU}-${__ITER}-${Date.now()}`;
  const payload = JSON.stringify({
    customerId: `cust-k6-${__VU}`,
    items: [{ sku: SKU, quantity: 1 }],
  });

  const res = http.post(`${BASE_URL}/api/v1/orders`, payload, {
    headers: {
      'Content-Type': 'application/json',
      'Idempotency-Key': uniqueKey,
    },
    timeout: '10s',
  });

  createLatency.add(res.timings.duration);
  const ok = check(res, {
    'status is 201': (r) => r.status === 201,
    'has orderId': (r) => {
      try {
        return Boolean(r.json('orderId'));
      } catch (_) {
        return false;
      }
    },
  });
  errorRate.add(!ok);
}
