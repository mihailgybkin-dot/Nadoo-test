import http from 'k6/http';
import { check, sleep } from 'k6';

const API = __ENV.API_BASE || 'https://api.nadoo.ru/v1';
const BBOX = 'lat_min=55.6&lat_max=55.9&lon_min=37.4&lon_max=37.8';

export const options = {
  scenarios: {
    ramp_500: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '2m', target: 500 },
        { duration: '5m', target: 500 },
        { duration: '1m', target: 0 },
      ],
      gracefulRampDown: '30s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.05'],
    http_req_duration: ['p(95)<3000'],
  },
};

export default function () {
  const r = Math.random();
  let res;
  if (r < 0.5) {
    res = http.get(`${API}/rental-listings?${BBOX}`, { tags: { name: 'rental_list' } });
  } else if (r < 0.85) {
    res = http.get(`${API}/task-listings?${BBOX}`, { tags: { name: 'task_list' } });
  } else if (r < 0.95) {
    res = http.get(`${API}/legal/documents`, { tags: { name: 'legal' } });
  } else {
    res = http.get('https://app.nadoo.ru/', { tags: { name: 'app_home' } });
  }
  check(res, { 'status ok': (x) => x.status >= 200 && x.status < 400 });
  sleep(0.4 + Math.random() * 0.8);
}

export function handleSummary(data) {
  return {
    stdout: textSummary(data),
    '/tmp/nadoo-k6-500vu.json': JSON.stringify(data),
    '/tmp/nadoo-k6-500vu-summary.txt': textSummary(data),
  };
}

function textSummary(data) {
  const m = data.metrics;
  const lines = [];
  lines.push('NADOO 500 VU catalog-read test');
  lines.push(`duration: ${data.state.testRunDurationMs}ms`);
  if (m.http_reqs) {
    lines.push(`http_reqs: ${m.http_reqs.values.count}`);
    lines.push(`rps: ${(m.http_reqs.values.rate || 0).toFixed(2)}`);
  }
  if (m.http_req_duration) {
    lines.push(`p95_ms: ${m.http_req_duration.values['p(95)']}`);
    lines.push(`p99_ms: ${m.http_req_duration.values['p(99)']}`);
  }
  if (m.http_req_failed) {
    lines.push(`error_rate: ${(100 * m.http_req_failed.values.rate).toFixed(3)}%`);
  }
  return lines.join('\n') + '\n';
}
