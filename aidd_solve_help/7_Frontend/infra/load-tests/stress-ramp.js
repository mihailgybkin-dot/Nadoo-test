import http from 'k6/http';
import { check, sleep } from 'k6';

const API = __ENV.API_BASE || 'https://api.nadoo.ru/v1';
const BBOX = 'lat_min=55.6&lat_max=55.9&lon_min=37.4&lon_max=37.8';

// Stress ramp: 50 -> 100 -> 200 -> 500 -> 750 -> 1000 -> 1500 VU
// 4 min per step + 2 min pause encoded as hold at plateau
export const options = {
  scenarios: {
    stress_ramp: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '2m', target: 50 },
        { duration: '4m', target: 50 },
        { duration: '2m', target: 100 },
        { duration: '4m', target: 100 },
        { duration: '2m', target: 200 },
        { duration: '4m', target: 200 },
        { duration: '2m', target: 500 },
        { duration: '4m', target: 500 },
        { duration: '2m', target: 750 },
        { duration: '4m', target: 750 },
        { duration: '2m', target: 1000 },
        { duration: '4m', target: 1000 },
        { duration: '2m', target: 1500 },
        { duration: '4m', target: 1500 },
        { duration: '2m', target: 0 },
      ],
      gracefulRampDown: '1m',
    },
  },
  thresholds: {
    http_req_failed: [{ threshold: 'rate<0.05', abortOnFail: false }],
    http_req_duration: [{ threshold: 'p(95)<3000', abortOnFail: false }],
  },
};

export default function () {
  const r = Math.random();
  let res;
  if (r < 0.5) {
    res = http.get(`${API}/rental-listings?${BBOX}`, { tags: { name: 'rental_list' } });
  } else if (r < 0.85) {
    res = http.get(`${API}/task-listings?${BBOX}`, { tags: { name: 'task_list' } });
  } else {
    res = http.get(`${API}/legal/documents`, { tags: { name: 'legal' } });
  }
  check(res, { 'status ok': (x) => x.status >= 200 && x.status < 400 });
  sleep(0.3 + Math.random() * 0.5);
}

export function handleSummary(data) {
  return {
    stdout: textSummary(data),
    '/tmp/nadoo-k6-stress.json': JSON.stringify(data),
    '/tmp/nadoo-k6-stress-summary.txt': textSummary(data),
  };
}

function textSummary(data) {
  const m = data.metrics;
  const lines = [];
  lines.push('NADOO stress ramp test');
  lines.push(`duration: ${data.state.testRunDurationMs}ms`);
  if (m.http_reqs) {
    lines.push(`http_reqs: ${m.http_reqs.values.count}`);
    lines.push(`max_rps: ${(m.http_reqs.values.rate || 0).toFixed(2)}`);
  }
  if (m.http_req_duration) {
    lines.push(`p95_ms: ${m.http_req_duration.values['p(95)']}`);
    lines.push(`max_ms: ${m.http_req_duration.values.max}`);
  }
  if (m.http_req_failed) {
    lines.push(`error_rate: ${(100 * m.http_req_failed.values.rate).toFixed(3)}%`);
  }
  if (m.vus_max) {
    lines.push(`vus_max: ${m.vus_max.values.max}`);
  }
  return lines.join('\n') + '\n';
}
