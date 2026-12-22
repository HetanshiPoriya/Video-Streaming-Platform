// Everybody watches the same new video: every request is a different guest whose view must be counted.
//   k6 run -e RATE=2000 load-tests/views.js
import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const RATE = Number(__ENV.RATE || 2000);
const RUN = Date.now();

export const options = {
  scenarios: {
    // A server that just started is slow for a few seconds. That is not what this test is about.
    warmup: {
      executor: 'constant-arrival-rate', rate: RATE / 4, timeUnit: '1s', duration: '5s', preAllocatedVUs: 100,
      env: { NAME: 'warmup' },
    },
    storm: {
      executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: __ENV.DURATION || '20s',
      startTime: '5s', preAllocatedVUs: 300, maxVUs: 600, env: { NAME: 'view' },
    },
  },
  thresholds: {
    checks: ['rate>0.999'],
    'http_req_duration{name:view}': ['p(95)<100'],
    'dropped_iterations{scenario:storm}': [`count<${RATE / 10}`], // the server kept up with the rate
  },
};

export function setup() {
  return { id: http.get(`${BASE}/api/trending`).json('videos.0.id') };
}

export default function ({ id }) {
  const response = http.post(`${BASE}/api/videos/${id}/views`, null, {
    headers: { 'User-Agent': `load-test ${RUN} ${__ENV.NAME} ${exec.scenario.iterationInTest}` }, // guests are told apart by it
    tags: { name: __ENV.NAME },
  });
  check(response, { counted: r => r.status === 204 });
}
