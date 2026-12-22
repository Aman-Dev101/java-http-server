import http from 'k6/http';
import { check } from 'k6';

export const options = {
  vus: Number(__ENV.VUS || 50),
  duration: '15s',
  noConnectionReuse: true, // same conditions for all three models
};

export default function () {
    const res = http.get(`http://127.0.0.1:8080${__ENV.TARGET || '/hello'}`);
  check(res, { 'status is 200': (r) => r.status === 200 });
}