#!/usr/bin/env bash
# Mide POST /cuentas/{numero}/abonos. Usa una base aparte (embargos_carga), que recrea en cada ejecución.
set -euo pipefail
cd "$(dirname "$0")/.."
sql() { docker compose exec -T postgres psql -qAt -v ON_ERROR_STOP=1 -U embargos "$@"; }

docker compose --profile carga up -d --wait postgres
docker compose --profile carga up -d cdj
sql -d postgres -c 'DROP DATABASE IF EXISTS embargos_carga WITH (FORCE)' -c 'CREATE DATABASE embargos_carga'
./mvnw -q -B package -DskipTests

DB_NAME=embargos_carga FLYWAY_LOCATIONS=classpath:db/migration CDJ_URL=http://localhost:8089 CDJ_API_KEY=clave-simulada \
  java -jar target/embargos-0.0.1-SNAPSHOT.jar > target/carga.log 2>&1 &
APP=$!
trap 'kill $APP 2>/dev/null || true' EXIT
until curl -sf localhost:8080/actuator/health > /dev/null; do
  kill -0 $APP || { tail -20 target/carga.log; exit 1; }
  sleep 0.5
done
sql -d embargos_carga < carga/datos.sql

K6="docker run --rm -i --add-host=host.docker.internal:host-gateway grafana/k6 run"
echo "Calentamiento de la JVM (10 s)..."
$K6 --quiet --no-thresholds --summary-mode=compact -e DURACION=10s - < carga/abonos.js > /dev/null
ESTADO=0
$K6 --quiet - < carga/abonos.js || ESTADO=$?

echo "Retenciones por estado del depósito al terminar:"
sql -d embargos_carga -c "SELECT estado_deposito, count(*) FROM movimiento WHERE tipo = 'RETENCION' GROUP BY 1 ORDER BY 1"
echo "Órdenes cuyo retenido no coincide con la suma de sus retenciones (debe ser 0):"
sql -d embargos_carga -c "SELECT count(*) FROM orden o WHERE retenido <> (SELECT coalesce(sum(valor), 0) FROM movimiento m WHERE m.oficio = o.oficio AND m.tipo = 'RETENCION')"
exit $ESTADO
