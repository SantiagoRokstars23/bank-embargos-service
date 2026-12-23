// 120 abonos/s: 10/s a una sola cuenta embargada y 110/s repartidos en 10.000 cuentas.
import http from 'k6/http';
import { check } from 'k6';
import { uuidv4 } from 'https://jslib.k6.io/k6-utils/1.4.0/index.js';

const URL = __ENV.URL || 'http://host.docker.internal:8080';
const escenario = (rate, exec) => ({
  executor: 'constant-arrival-rate', rate, timeUnit: '1s', duration: __ENV.DURACION || '45s',
  preAllocatedVUs: rate * 2, maxVUs: rate * 6, exec,
});

export const options = {
  scenarios: { repartidos: escenario(110, 'repartidos'), caliente: escenario(10, 'caliente') },
  thresholds: {
    'http_req_duration': ['p(95)<=300'],
    'http_req_duration{scenario:repartidos}': ['p(95)<=300'],
    'http_req_duration{scenario:caliente}': ['p(95)<=300'],
    'http_req_failed': ['rate==0'],
    'dropped_iterations': ['count==0'],
  },
};

function abonar(cuenta) {
  const r = http.post(`${URL}/cuentas/${cuenta}/abonos`, JSON.stringify({ idAbono: uuidv4(), valor: 1000 }), {
    headers: { 'Content-Type': 'application/json', 'X-Consumidor': 'NUCLEO' },
    tags: { name: 'abonos' }, timeout: '5s',
  });
  check(r, { 'responde 200': (x) => x.status === 200 });
}

export function repartidos() {
  abonar('C-' + String(1 + Math.floor(Math.random() * 10000)).padStart(6, '0'));
}

export function caliente() {
  abonar('CALIENTE-1');
}
