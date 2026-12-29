import http from 'k6/http';
import { check } from 'k6';

const BASE_URL = __ENV.ORDER_API_URL || 'http://localhost:8081';
const VUS = Number(__ENV.VUS || 50);
const SKU = __ENV.SKU || 'SKU-FLASH-999';

export const options = {
  scenarios: {
    flash_sale_burst: {
      executor: 'per-vu-iterations',
      vus: VUS,
      iterations: 1,
      maxDuration: '30s',
    },
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(95)', 'p(99)', 'max'],
};

export default function () {
  const res = http.post(
    `${BASE_URL}/api/v1/orders`,
    JSON.stringify({
      customerId: `cust-flash-${__VU}`,
      items: [{ sku: SKU, quantity: 1 }],
    }),
    {
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': `flash-${Date.now()}-${__VU}-${__ITER}`,
      },
      timeout: '10s',
    }
  );

  check(res, {
    'ingested as 201': (r) => r.status === 201,
  });
}
