#!/usr/bin/env bash
# Mide cuántas compras por segundo acepta cada versión de booking, con las mismas 2 CPU y 768 MB.
#   ./comparar.sh                    todas las versiones
#   VERSIONES="mvc webflux" DEMORAS="50" PERSONAS="50" ./comparar.sh
# Imágenes: booking-service-cinema:contract (Spring MVC), :webflux y :python.
set -euo pipefail
cd "$(dirname "$0")"
VERSIONES="${VERSIONES:-mvc mvc-hilos-normales webflux python}" DEMORAS="${DEMORAS:-50 500}" PERSONAS="${PERSONAS:-50 500}"
TOKEN="$(python3 - << 'PY'
import base64, hashlib, hmac, json, time
part = lambda data: base64.urlsafe_b64encode(json.dumps(data).encode()).rstrip(b"=")
body = part({"alg": "HS256", "typ": "JWT"}) + b"." + part({"sub": "ana@example.com", "type": "access", "exp": int(time.time()) + 86400})
sign = hmac.new(b"contrato-valor-falso-de-32-caracteres", body, hashlib.sha256).digest()
print((body + b"." + base64.urlsafe_b64encode(sign).rstrip(b"=")).decode())
PY
)"
export IMAGEN HILOS_VIRTUALES DEMORA_MS
dc() { docker compose "$@" 2> /dev/null; }
sql() { dc exec -T postgres psql -qU ci -d booking -c "$1" > /dev/null; }
sano() { for _ in $(seq 1 90); do curl -sf localhost:58004/health > /dev/null && return; sleep 1; done; docker compose logs booking | tail -20; exit 1; }
comprar() { dc run --rm --no-deps -T -e TOKEN="$TOKEN" -e PERSONAS="$1" -e DURACION="$2" -e RONDA="$3" ${SIN_FUNCION:+-e SIN_FUNCION=1} k6 run -q /compra.js; }
trap 'docker compose --profile carga down -v > /dev/null 2>&1' EXIT

docker compose --profile carga down -v > /dev/null 2>&1
IMAGEN=booking-service-cinema:contract HILOS_VIRTUALES=true DEMORA_MS=0
dc up -d --wait postgres redis; dc up -d booking; sano # crea las tablas
sql "INSERT INTO users (id, email, first_name, last_name, phone, role, is_active) VALUES (7, 'ana@example.com', 'Ana', 'Ruiz', '3', 'customer', true)"
sql "INSERT INTO movies (id, title, price, available_tickets, max_capacity, is_active) VALUES (2, 'Los Domingos', 20000, 900, 900, true)"

echo "| Versión | catalog tarda | Personas a la vez | Compras por segundo | La mitad, en (ms) | El 95 %, en (ms) | Errores (%) | Memoria |"
echo "|---|---|---|---|---|---|---|---|"
for version in $VERSIONES; do
  HILOS_VIRTUALES=true
  case "$version" in
    mvc) IMAGEN=booking-service-cinema:contract ;;
    mvc-hilos-normales) IMAGEN=booking-service-cinema:contract HILOS_VIRTUALES=false ;;
    *) IMAGEN="booking-service-cinema:$version" ;;
  esac
  for DEMORA_MS in $DEMORAS; do
    dc up -d --no-deps catalog; dc up -d --no-deps --force-recreate booking; sano
    comprar 50 20s 1 > /dev/null # calentamiento: Java arranca despacio
    for personas in $PERSONAS; do
      sql "TRUNCATE purchases, purchase_lines, tickets, booking_outbox"; dc exec -T redis redis-cli flushall > /dev/null
      resultado="$(comprar "$personas" 30s 2)"
      memoria="$(docker stats --no-stream --format '{{.MemUsage}}' "$(docker compose ps -q booking)" | cut -d/ -f1)"
      echo "| $version | $DEMORA_MS ms | $personas | $resultado | $memoria |"
    done
  done
done
