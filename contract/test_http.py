"""Contrato HTTP de booking: lo que usan la web, el escáner, admin, user y catalog."""
from concurrent.futures import ThreadPoolExecutor

import httpx
import pytest
from harness import API, INTERNAL, bearer, new_showtime, post_purchase, sql

PURCHASE = {"id", "user_id", "movie_id", "quantity", "total_amount", "status", "created_at", "is_confirmed",
            "movie_title", "user_full_name", "tickets", "lines"}


def get(path, **kw):
    return httpx.get(f"{API}{path}", timeout=20, **kw)


def post(path, who="ana", **kw):
    return httpx.post(f"{API}{path}", headers=bearer(who), timeout=20, **kw)


def test_precios_y_cotizacion(bus):
    pricing = get("/pricing?movie_id=2").json()
    assert pricing["ticket_prices"] == {"general": 20000, "preferential": 25700}
    assert pricing["preferential_rows"] == ["K", "L", "M", "N", "O", "P"]
    assert get("/pricing?movie_id=999").status_code == 404
    quote = httpx.post(f"{API}/quote", json={"movie_id": 2, "quantity": 2, "selected_seats": ["A1", "K1"]}, timeout=20)
    assert quote.json()["total"] == 45700


def test_la_compra_cobra_lo_mismo_que_la_cotizacion(buy):
    p = buy(seats=["A1", "K1"])
    assert p.body["total_amount"] == 45700.0 and PURCHASE <= set(p.body)


@pytest.mark.parametrize("body", [
    {"quantity": 0}, {"quantity": 11}, {"selected_seats": ["A1", "A2"]}, {"selected_seats": ["zz"]},
    {"quantity": 2, "selected_seats": ["A1", "A1"]}])
def test_compras_invalidas(bus, body):
    assert post_purchase(**body).status_code == 422


def test_compras_imposibles(bus):
    assert post_purchase(movie_id=999).status_code == 404
    assert post_purchase(showtime_id=9999).status_code == 404
    assert httpx.post(API, json={"movie_id": 2, "quantity": 1}, timeout=20).status_code in (401, 403)


def test_reintentar_no_compra_dos_veces(buy):
    """Se corta la conexión y la web repite la petición, incluso antes de que termine la primera."""
    attempt = {"headers": {**bearer(), "Idempotency-Key": "intento-1"}, "timeout": 30,
               "json": {"movie_id": 2, "quantity": 1, "showtime_id": (show := new_showtime()), "selected_seats": ["F1"]}}
    with ThreadPoolExecutor(5) as pool:
        answers = [job.result() for job in [pool.submit(httpx.post, API, **attempt) for _ in range(5)]]
    assert {(a.status_code, a.json()["id"]) for a in answers} == {(201, answers[0].json()["id"])}
    assert sql("SELECT count(*) FROM purchases WHERE showtime_id = %s", show) == [(1,)]

    beto = httpx.post(API, **{**attempt, "headers": {**bearer("beto"), "Idempotency-Key": "intento-1"}})
    assert beto.status_code == 409  # la clave de otra persona no da acceso a su compra


def test_reintentar_una_compra_cancelada_compra_de_nuevo(bus):
    attempt = {"headers": {**bearer(), "Idempotency-Key": "intento-2"}, "timeout": 30, "json": {"movie_id": 2, "quantity": 1}}
    first = httpx.post(API, **attempt).json()["id"]
    sql("UPDATE purchases SET status = 'CANCELLED' WHERE id = %s RETURNING id", first)
    assert httpx.post(API, **attempt).json()["id"] != first


def test_no_se_venden_funciones_que_ya_empezaron(bus):
    assert post_purchase(showtime_id=8501).status_code == 400  # empezó hace un minuto
    assert post_purchase(showtime_id=8060).status_code == 201  # empieza en una hora
    assert post_purchase(show_date="2020-01-01", show_time="19:00").status_code == 400


def test_se_puede_cancelar_hasta_media_hora_antes(buy):
    for showtime, expected in ((8120, 200), (8020, 400)):  # en dos horas, en veinte minutos
        p = buy(showtime_id=showtime).reserve().approve().becomes("confirmed")
        assert post(f"/{p.id}/cancel").status_code == expected


def test_cada_quien_ve_lo_suyo(buy):
    p = buy()
    assert get(f"/{p.id}", headers=bearer()).json()["id"] == p.id
    assert get(f"/{p.id}", headers=bearer("beto")).status_code == 404
    assert p.id in [x["id"] for x in get("?limit=50", headers=bearer()).json()]


def test_reembolso(bus, buy, neighbours):
    p = buy(seats=["C1"])
    assert post(f"/{p.id}/cancel").status_code == 400  # aún no está pagada
    p.reserve().approve().becomes("confirmed")
    assert post(f"/{p.id}/cancel", "beto").status_code == 404
    assert post(f"/{p.id}/cancel").json()["status"] == "refunded"
    assert neighbours.refunds.count(p.id) == 1
    assert bus.wait("order.refunded", p.id)["transaction_id"] == f"tx-{p.id}"
    assert post(f"/{p.id}/cancel").status_code == 400  # no se devuelve dos veces


def test_validar_boleta_en_la_entrada(bus, buy):
    p = buy(seats=["D1"]).reserve().approve().becomes("confirmed")
    code = get(f"/{p.id}", headers=bearer()).json()["tickets"][0]["ticket_code"]
    assert post(f"/tickets/{code}/validate").status_code == 403  # un cliente no puede
    assert post("/tickets/NO-EXISTE/validate", "portero").status_code == 404
    assert post(f"/tickets/{code}/validate", "portero").json()["status"] == "used"
    assert post(f"/tickets/{code}/validate", "portero").status_code == 409  # segunda vez
    assert bus.wait("ticket.validated", p.id)["ticket_code"] == code


def test_sillas_ocupadas(buy):
    show = new_showtime()
    buy(seats=["E1", "E2"], showtime=show).reserve().approve().becomes("confirmed")
    buy(seats=["E3"], showtime=show)  # sin pagar no cuenta
    assert sorted(get(f"/showtimes/{show}/occupied-seats").json()["seats"]) == ["E1", "E2"]


@pytest.mark.parametrize("path, keys", [
    ("/internal/users/7/purchases", None),
    ("/internal/admin/purchases", None),
    ("/internal/movies/2/used-ticket?user_email=ana@example.com", {"has_used_ticket", "first_name"}),
    ("/internal/admin/reports/sales", {"total_purchases", "total_revenue", "total_tickets_sold", "currency",
                                       "average_purchase_amount", "total_refunds", "total_refunded_amount",
                                       "total_cancelled"}),
    ("/internal/admin/reports/by-movie", {"items", "currency"}),
    ("/internal/admin/reports/by-date?period=daily", {"items", "period_type", "currency"})])
def test_rutas_internas(buy, path, keys):
    buy().reserve().approve().becomes("confirmed")
    assert get(path).status_code == 401
    body = get(path, headers=INTERNAL).json()
    assert set(body) == keys if keys else len(body) > 0


def test_solo_valen_los_tokens_que_firma_auth(bus):
    """Con la clave pública del JWKS no se puede firmar uno que pase, ni sirven uno de otra clave, de otro emisor,
    sin tipo o de refresco."""
    import time

    import jwt
    from cryptography.hazmat.primitives.asymmetric import rsa
    from harness import JWT_KEY

    def firmado(clave=JWT_KEY, **cambios):
        claims = {"sub": "ana@example.com", "type": "access", "iss": "cinemaplus-auth", "exp": int(time.time()) + 600}
        claims = {k: v for k, v in {**claims, **cambios}.items() if v is not None}
        return {"Authorization": f"Bearer {jwt.encode(claims, clave, algorithm='RS256', headers={'kid': 'contrato'})}"}

    mis_compras = API
    assert httpx.get(mis_compras, headers=firmado(), timeout=10).status_code == 200
    otra = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    for headers in (firmado(clave=otra), firmado(iss="otro"), firmado(type=None), firmado(type="refresh"),
                    firmado(exp=None)):
        assert httpx.get(mis_compras, headers=headers, timeout=10).status_code == 401
