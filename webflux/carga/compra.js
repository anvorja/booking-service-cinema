// Cada persona compra una silla distinta, una compra tras otra.
import http from 'k6/http';
import { check } from 'k6';

export const options = {
  vus: Number(__ENV.PERSONAS),
  duration: __ENV.DURACION,
  summaryTrendStats: ['med', 'p(95)'],
};

export default function () {
  const showtime = __VU * 100000 + __ITER + Number(__ENV.RONDA) * 50;
  const body = __ENV.SIN_FUNCION ? { movie_id: 2, quantity: 1 }
    : { movie_id: 2, quantity: 1, showtime_id: showtime, selected_seats: ['A1'] };
  const res = http.post('http://booking:8004/api/v1/purchases',
    JSON.stringify(body),
    { headers: { 'Content-Type': 'application/json', 'Idempotency-Key': `ronda-${__ENV.RONDA}-${__VU}-${__ITER}`, Authorization: `Bearer ${__ENV.TOKEN}` }, timeout: '60s' });
  check(res, { comprada: (r) => r.status === 201 });
}

export function handleSummary(data) {
  const m = data.metrics;
  const ok = m.checks.values.passes;
  const total = ok + m.checks.values.fails;
  const seconds = data.state.testRunDurationMs / 1000;
  return { stdout: `${(ok / seconds).toFixed(0)} | ${m.http_req_duration.values.med.toFixed(0)} | `
    + `${m.http_req_duration.values['p(95)'].toFixed(0)} | ${(100 * (total - ok) / total).toFixed(1)}` };
}
