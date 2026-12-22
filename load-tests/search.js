// People typing and searching, mostly for words that exist, sometimes with a typing mistake.
//   k6 run load-tests/search.js
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const WORDS = ['cricket', 'guitar', 'java', 'mountain', 'coffee', 'robot', 'physics', 'festival', 'yoga', 'chess',
  'street food', 'python tutorial', 'football highlights'];
const TYPOS = ['crciket', 'guitr', 'montain', 'phisics', 'festval'];
const pick = list => list[Math.floor(Math.random() * list.length)];

export const options = {
  scenarios: {
    search: {
      executor: 'constant-arrival-rate', rate: Number(__ENV.RATE || 100), timeUnit: '1s',
      duration: __ENV.DURATION || '20s', preAllocatedVUs: 50, maxVUs: 200,
    },
  },
  thresholds: {
    checks: ['rate>0.999'],
    'http_req_duration{name:search}': ['p(95)<200'],
    'http_req_duration{name:typo}': ['p(95)<300'],
    'http_req_duration{name:suggest}': ['p(95)<100'],
  },
};

export default function () {
  const dice = Math.random();
  const name = dice < 0.5 ? 'suggest' : dice < 0.95 ? 'search' : 'typo';
  const text = name === 'suggest' ? pick(WORDS).slice(0, 4) : pick(name === 'typo' ? TYPOS : WORDS);
  const path = name === 'suggest' ? '/api/search/suggest' : '/api/search';
  const response = http.get(`${BASE}${path}?q=${encodeURIComponent(text)}`, { tags: { name } });
  check(response, { ok: r => r.status === 200 && r.body.length > 50 });
}
