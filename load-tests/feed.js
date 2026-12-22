// Signed-in people open the home page: their feed, the trending list and one video page.
//   k6 run load-tests/feed.js
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const USERS = 20;
const SUBSCRIPTIONS = 50;
const JSON_BODY = { headers: { 'Content-Type': 'application/json' } };

export const options = {
  scenarios: {
    home: {
      executor: 'constant-arrival-rate', rate: Number(__ENV.RATE || 100), timeUnit: '1s',
      duration: __ENV.DURATION || '20s', preAllocatedVUs: 50, maxVUs: 200,
    },
  },
  thresholds: {
    checks: ['rate>0.999'],
    'http_req_duration{name:feed}': ['p(95)<100'],
    'http_req_duration{name:trending}': ['p(95)<100'],
    'http_req_duration{name:video}': ['p(95)<100'],
  },
};

export function setup() {
  const run = Date.now().toString(36);
  const tokens = [];
  for (let user = 0; user < USERS; user++) {
    const created = http.post(`${BASE}/api/auth/register`, JSON.stringify({
      email: `viewer_${run}_${user}@load.test`, password: `load-${run}-${user}`, handle: `v_${run}_${user}`,
      channelName: 'Load test viewer',
    }), JSON_BODY);
    const token = created.json('tokens.accessToken');
    const headers = { Authorization: `Bearer ${token}` };
    http.batch(Array.from({ length: SUBSCRIPTIONS }, (_, i) =>
      ['POST', `${BASE}/api/channels/channel${1 + ((user * 23 + i * 7) % 500)}/subscribe`, null, { headers }]));
    tokens.push(token);
  }
  return { tokens };
}

export default function ({ tokens }) {
  const headers = { Authorization: `Bearer ${tokens[Math.floor(Math.random() * tokens.length)]}` };
  const [feed, trending] = http.batch([
    ['GET', `${BASE}/api/feed`, null, { headers, tags: { name: 'feed' } }],
    ['GET', `${BASE}/api/trending`, null, { headers, tags: { name: 'trending' } }],
  ]);
  check(feed, { 'feed has videos': r => r.status === 200 && r.json('videos').length === 20 });
  check(trending, { 'trending has videos': r => r.status === 200 && r.json('videos').length > 0 });
  const video = http.get(`${BASE}/api/videos/${feed.json('videos.0.id')}`, { headers, tags: { name: 'video' } });
  check(video, { 'video opens': r => r.status === 200 });
}
