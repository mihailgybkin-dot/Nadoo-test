import http from 'k6/http';
import { check, sleep } from 'k6';

const API = __ENV.API_BASE || 'https://api.nadoo.ru/v1';
const BBOX = 'lat_min=55.6&lat_max=55.9&lon_min=37.4&lon_max=37.8';

export const options = {
  vus: 10,
  duration: '1m',
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<2000'],
  },
};

export default function () {
  const r = Math.random();
  let res;
  if (r < 0.45) {
    res = http.get(`${API}/rental-listings?${BBOX}`);
  } else if (r < 0.85) {
    res = http.get(`${API}/task-listings?${BBOX}`);
  } else if (r < 0.95) {
    res = http.get(`${API}/legal/documents`);
  } else {
    res = http.get('https://app.nadoo.ru/', { tags: { name: 'app_home' } });
  }
  check(res, { 'status 2xx': (x) => x.status >= 200 && x.status < 300 });
  sleep(0.3 + Math.random() * 0.7);
}
