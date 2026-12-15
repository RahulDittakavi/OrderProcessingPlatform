import http from 'k6/http';
import { check } from 'k6';
import { Rate, Trend } from 'k6/metrics';

const serverErrors = new Rate('order_create_server_error_rate');
const orderDuration = new Trend('order_create_duration');
const baseUrl = (__ENV.BASE_URL || 'http://localhost:9000').replace(/\/+$/, '');
const productId = __ENV.PRODUCT_ID || '';
const runId = __ENV.RUN_ID || `${Date.now()}`;
const ratePerSecond = Number(__ENV.RATE_PER_SECOND || 1);
const duration = __ENV.DURATION || '1m';

export const options = {
  scenarios: {
    order_creation: {
      executor: 'constant-arrival-rate',
      rate: ratePerSecond,
      timeUnit: '1s',
      duration,
      preAllocatedVUs: 5,
      maxVUs: 10,
    },
  },
  thresholds: {
    checks: ['rate>0.95'],
    order_create_server_error_rate: ['rate<0.005'],
    order_create_duration: ['p(95)<500'],
  },
};

export default function () {
  if (!productId) {
    throw new Error('Set PRODUCT_ID to a product with available inventory.');
  }

  const response = http.post(
    `${baseUrl}/api/orders`,
    JSON.stringify({ productId, quantity: 1 }),
    {
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': `k6-${runId}-${__VU}-${__ITER}`,
      },
      timeout: '10s',
    },
  );

  serverErrors.add(response.status >= 500);
  orderDuration.add(response.timings.duration);
  check(response, {
    'order request returned 201': (result) => result.status === 201,
  });
}
