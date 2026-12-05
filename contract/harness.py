"""Herramientas de las pruebas de contrato: Docker, Kafka, Postgres y los servicios vecinos simulados."""
import itertools
import json
import os
import subprocess
import threading
import time
from datetime import datetime, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from zoneinfo import ZoneInfo

import httpx
import jwt
import psycopg
from confluent_kafka import Consumer, ConsumerGroupState, Producer, TopicPartition
from confluent_kafka.admin import AdminClient, NewTopic
from cryptography.hazmat.primitives.asymmetric import rsa
from jsonschema import Draft7Validator

HERE = Path(__file__).parent
KAFKA = "localhost:49092"
API = "http://localhost:48004/api/v1/purchases"
# Hace de auth-service: firma los tokens con una clave RSA nueva en cada corrida y publica la pública en su JWKS.
JWT_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)
JWKS = {"keys": [{**json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(JWT_KEY.public_key())),
                  "kid": "contrato", "alg": "RS256", "use": "sig"}]}
INTERNAL = {"X-Internal-Token": "interno-falso"}
CONSUMED = ["user.registered", "user.deactivated", "movie.created", "movie.updated", "movie.deactivated",
            "inventory.reserved", "inventory.insufficient", "payment.success", "payment.failed"]
TOPICS = CONSUMED + [f"{t}.dlq" for t in CONSUMED] + [
    "order.created", "order.refunded", "inventory.release", "payment.initiated", "purchase.confirmed", "ticket.validated"]
USERS = {"ana": 7, "beto": 8, "portero": 9}


def compose(*args: str, check: bool = True) -> str:
    run = subprocess.run(["docker", "compose", "-f", str(HERE / "docker-compose.yml"), *args],
                         capture_output=True, text=True, env=os.environ)
    if check and run.returncode:
        raise RuntimeError(f"{' '.join(args)}: {run.stderr[-1500:]}")
    return run.stdout


def until(check, timeout: float, what: str, every: float = 0.3):
    end = time.time() + timeout
    while time.time() < end:
        value = check()
        if value:
            return value
        time.sleep(every)
    raise AssertionError(f"No ocurrió en {timeout:.0f}s: {what}")


def starts_at(showtime: int) -> datetime:
    """Las funciones 8000 + n empiezan dentro de n minutos (8500 + n: hace n minutos). El resto, muy lejos."""
    now = datetime.now(ZoneInfo("America/Bogota"))
    if showtime >= 8500:
        return now - timedelta(minutes=showtime - 8500)
    return now + timedelta(minutes=showtime - 8000) if showtime >= 8000 else datetime(2099, 1, 1, 19)


class Neighbours:
    """catalog (funciones y mapa de sillas) y payment (reembolsos)."""

    def __init__(self):
        self.refunds: list[int] = []
        self.stumbles: dict[int, int] = {}  # función → cuántas consultas más responde 503
        self.showtime_calls: dict[int, int] = {}
        fake = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def reply(self, code, body):
                raw = json.dumps(body).encode()
                self.send_response(code)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)

            def do_GET(self):
                if self.path == "/api/v1/auth/jwks.json":
                    return self.reply(200, JWKS)
                parts = self.path.split("?")[0].strip("/").split("/")
                if parts[-1] == "seats":  # sin plantilla de sala: cualquier silla existe
                    return self.reply(404, {})
                if parts[-2] == "showtimes" and int(parts[-1]) < 9000:
                    show = int(parts[-1])
                    fake.showtime_calls[show] = fake.showtime_calls.get(show, 0) + 1
                    if fake.stumbles.get(show, 0) > 0:
                        fake.stumbles[show] -= 1
                        return self.reply(503, {})
                    starts = starts_at(show)
                    return self.reply(200, {"id": int(parts[-1]), "show_date": f"{starts:%Y-%m-%d}",
                                            "show_time": f"{starts:%H:%M}",
                                            "available_tickets": 100, "capacity": 100, "format": "2d_dubbed",
                                            "theater_name": "Chipichape", "theater_location": "Cali"})
                return self.reply(404, {})

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                if self.headers.get("X-Internal-Token") != INTERNAL["X-Internal-Token"]:
                    return self.reply(401, {})
                fake.refunds.append(body["order_id"])
                return self.reply(200, {"reference": "ref", "refund_status": "voided", "detail": "Anulada"})

        server = ThreadingHTTPServer(("0.0.0.0", 48080), Handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()


class Bus:
    """Publica mensajes y guarda todo lo que pasa por los topics."""

    def __init__(self):
        admin = AdminClient({"bootstrap.servers": KAFKA})
        for future in admin.create_topics([NewTopic(t, 1, 1) for t in TOPICS]).values():
            future.result(20)
        self.producer = Producer({"bootstrap.servers": KAFKA})
        self.seen: list[tuple[str, object]] = []
        self.keys: list[bytes | None] = []  # la clave de cada mensaje de seen, en el mismo orden
        self.headers: list[dict[str, str]] = []  # y sus encabezados
        self.consumer = Consumer({"bootstrap.servers": KAFKA, "group.id": "observador", "enable.auto.commit": False})
        self.consumer.assign([TopicPartition(t, 0, 0) for t in TOPICS])
        self.alive = True
        threading.Thread(target=self._listen, daemon=True).start()

    def _listen(self):
        while self.alive:
            msg = self.consumer.poll(0.2)
            if msg is None or msg.error():
                continue
            try:
                payload = json.loads(msg.value())
            except ValueError:
                payload = msg.value()
            self.keys.append(msg.key())
            self.headers.append({k: v.decode() for k, v in msg.headers() or []})
            self.seen.append((msg.topic(), payload))

    def send(self, topic: str, payload, headers: dict[str, str] | None = None) -> None:
        self.producer.produce(topic, payload if isinstance(payload, bytes) else json.dumps(payload).encode(),
                              headers=list((headers or {}).items()))
        assert self.producer.flush(20) == 0

    @staticmethod
    def _belongs(payload, order: int) -> bool:
        return isinstance(payload, dict) and order in (
            payload.get("order_id"), payload.get("purchase_id"), (payload.get("order_context") or {}).get("order_id"))

    def events(self, topic: str, order: int) -> list[dict]:
        return [p for t, p in list(self.seen) if t == topic and self._belongs(p, order)]

    def keys_of(self, topic: str, order: int) -> list[bytes | None]:
        return [k for (t, p), k in zip(list(self.seen), list(self.keys)) if t == topic and self._belongs(p, order)]

    def headers_of(self, topic: str, order: int) -> list[dict[str, str]]:
        return [h for (t, p), h in zip(list(self.seen), list(self.headers)) if t == topic and self._belongs(p, order)]

    def wait(self, topic: str, order: int, timeout: float = 20) -> dict:
        event = until(lambda: self.events(topic, order), timeout, f"{topic} de la compra {order}")[0]
        schema = HERE / "schemas" / f"{topic}-value.json"
        if schema.exists():
            errors = [f"{'/'.join(map(str, e.path))}: {e.message}"
                      for e in Draft7Validator(json.loads(schema.read_text())).iter_errors(event)]
            assert not errors, f"{topic} no cumple su esquema: {errors}"
        return event


def booking_consuming() -> bool:
    """El grupo de booking ya tiene sus particiones. Tras un corte, Kafka espera a dar por muertos a los consumidores
    que no alcanzaron a salir (unos 45 s) antes de repartirlas."""
    admin = AdminClient({"bootstrap.servers": KAFKA})
    try:
        [group] = admin.describe_consumer_groups(["booking-contract"], request_timeout=10).values()
        found = group.result(15)
    except Exception:
        return False
    return found.state == ConsumerGroupState.STABLE and any(
        member.assignment and member.assignment.topic_partitions for member in found.members)


def bearer(who: str = "ana") -> dict:
    claims = {"sub": f"{who}@example.com", "type": "access", "iss": "cinemaplus-auth", "exp": int(time.time()) + 600}
    return {"Authorization": f"Bearer {jwt.encode(claims, JWT_KEY, algorithm='RS256', headers={'kid': 'contrato'})}"}


def sql(query: str, *params):
    with psycopg.connect("postgresql://ci:ci@localhost:45432/cinema_booking") as db:
        return db.execute(query, params).fetchall()


def healthy() -> bool:
    try:
        return httpx.get("http://localhost:48004/health", timeout=3).status_code == 200
    except httpx.HTTPError:
        return False


_showtimes = itertools.count(100)


def new_showtime() -> int:
    """Una función nueva por prueba: las sillas no chocan entre pruebas."""
    return next(_showtimes)


def post_purchase(who="ana", timeout=30, headers=None, **body) -> httpx.Response:
    return httpx.post(API, json={"movie_id": 2, "quantity": 1, **body}, headers={**bearer(who), **(headers or {})},
                      timeout=timeout)


def status(order: int) -> str:
    return sql("SELECT lower(status::text) FROM purchases WHERE id = %s", order)[0][0]


class Purchase:
    """Una compra y lo que responderían inventory y payment."""

    def __init__(self, bus: Bus, seats=None, showtime=None, who="ana", headers=None, **body):
        self.bus = bus
        if seats:
            body |= {"selected_seats": seats, "quantity": len(seats), "showtime_id": showtime or new_showtime()}
        res = post_purchase(who, headers=headers, **body)
        assert res.status_code == 201, res.text
        self.response_headers = res.headers
        self.body = res.json()
        self.id = self.body["id"]

    def reserve(self, headers: dict[str, str] | None = None) -> "Purchase":
        self.bus.send("inventory.reserved", {"order_id": self.id, "movie_id": 2, "quantity": self.body["quantity"],
                                             "remaining": 9, "user_id": 7, "user_email": "ana@example.com"}, headers)
        self.initiated = self.bus.wait("payment.initiated", self.id)
        return self

    def approve(self) -> "Purchase":
        self.bus.send("payment.success", {**self.initiated["order_context"], "transaction_id": f"tx-{self.id}",
                                          "payment_reference": f"ref-{self.id}", "payment_method_type": "CARD",
                                          "payment_last_four": "4242"})
        return self

    def decline(self) -> "Purchase":
        self.bus.send("payment.failed", {"order_id": self.id, "user_id": 7, "user_email": "ana@example.com",
                                         "movie_id": 2, "quantity": self.body["quantity"], "total_amount": 1.0,
                                         "failure_reason": "Wompi rechazó el pago."})
        return self

    def becomes(self, expected: str, timeout: float = 20) -> "Purchase":
        until(lambda: status(self.id) == expected, timeout, f"compra {self.id} {expected} (está {status(self.id)})")
        return self
