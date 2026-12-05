"""Contrato de la compra por Kafka: booking decide cada paso según lo que responden inventory y payment."""
import time
from datetime import datetime, timedelta, timezone

from harness import booking_consuming, compose, healthy, new_showtime, post_purchase, sql, status, until


def test_b01_comprar_pide_la_reserva(bus, buy):
    p = buy(quantity=2)
    event = bus.wait("order.created", p.id)
    assert (event["movie_id"], event["quantity"], event["user_email"]) == (2, 2, "ana@example.com")
    assert p.body["status"] == "pending"


def test_b02_con_cupo_pide_el_cobro(bus, buy):
    p = buy(seats=["A1", "A2"]).reserve()
    assert p.initiated["flow"] == "wompi" and p.initiated["amount"] == 40000.0
    left = datetime.fromisoformat(p.initiated["expires_at"]) - datetime.now(timezone.utc)
    assert timedelta(minutes=9) < left <= timedelta(minutes=10)
    assert [t["seat"] for t in p.initiated["order_context"]["tickets"]] == ["A1", "A2"]


def test_b03_el_enlace_no_cambia_si_el_cobro_se_pide_otra_vez(bus, buy):
    p = buy().reserve()
    again = until(lambda: bus.events("payment.initiated", p.id)[1:], 75, "el reconciliador reenvía payment.initiated")
    assert again[0]["expires_at"] == p.initiated["expires_at"]


def test_b04_pagada_queda_confirmada_una_sola_vez(bus, buy):
    p = buy(seats=["A1", "P9"]).reserve().approve().approve().becomes("confirmed")
    event = bus.wait("purchase.confirmed", p.id)
    assert {t["seat"] for t in event["tickets"]} == {"A1", "P9"}
    assert event["user_email"] == "ana@example.com" and event["payment_last_four"] == "4242"
    buy().reserve()  # cuando esta avanza, los repetidos ya pasaron
    assert len(bus.events("purchase.confirmed", p.id)) == 1
    assert sql("SELECT count(*) FROM tickets WHERE purchase_id = %s", p.id) == [(2,)]


def test_b05_rechazada_libera_cupo(bus, buy):
    p = buy(quantity=3).reserve().decline().becomes("cancelled")
    assert bus.wait("inventory.release", p.id)["quantity"] == 3


def test_b06_rechazada_libera_las_sillas_de_cualquier_fila(bus, buy):
    show = new_showtime()
    buy(seats=["A1", "J5", "K7", "P9"], showtime=show).reserve().decline().becomes("cancelled")
    for seat in ("A1", "J5", "K7", "P9"):
        res = until(lambda: (r := post_purchase("beto", selected_seats=[seat], showtime_id=show)).status_code == 201
                    and r or None, 4, f"la silla {seat} vuelve a estar a la venta", every=1)
        assert res.status_code == 201


def test_b07_sin_cupo_se_cancela_y_no_libera_nada(bus, buy):
    p = buy()
    bus.send("inventory.insufficient", {"order_id": p.id, "movie_id": 2, "quantity_requested": 1,
                                        "user_id": 7, "user_email": "ana@example.com"})
    p.becomes("cancelled")
    time.sleep(2)
    assert bus.events("inventory.release", p.id) == []


def test_b08_pago_tardio_se_devuelve(bus, buy, neighbours):
    p = buy().reserve().decline().becomes("cancelled").approve()
    until(lambda: p.id in neighbours.refunds, 20, "reembolso del pago tardío")
    assert status(p.id) == "cancelled"


def test_b09_una_silla_no_se_vende_dos_veces(bus, buy):
    show = new_showtime()
    first = buy(seats=["B1"], showtime=show)
    assert post_purchase("beto", selected_seats=["B1"], showtime_id=show).status_code == 409  # retenida
    first.reserve().approve().becomes("confirmed")
    assert post_purchase("beto", selected_seats=["B1"], showtime_id=show).status_code == 409  # vendida


def test_b10_sin_respuesta_de_inventory_se_cancela(bus, buy):
    buy().becomes("cancelled", timeout=90)


def test_b11_mensaje_que_no_se_puede_procesar_se_aparta(bus, buy):
    broken = {"order_id": "no-es-un-numero"}
    bus.send("payment.success", broken)
    until(lambda: [p for t, p in bus.seen if t == "payment.success.dlq" and p["original_payload"] == broken],
          20, "mensaje en payment.success.dlq")
    buy().reserve()


def test_b12_mensaje_que_no_es_json_no_atasca_las_compras(bus, buy):
    bus.send("payment.success", b"esto no es json")
    buy().reserve().approve().becomes("confirmed", timeout=40)


def test_b13_kafka_caido_al_comprar_no_pierde_la_orden(bus, buy):
    compose("stop", "kafka")
    try:
        start = time.time()
        p = buy()
        assert time.time() - start < 10, "la persona no debe esperar a Kafka"
    finally:
        compose("up", "-d", "--wait", "kafka")
    bus.wait("order.created", p.id, 60)


def test_b14_kafka_caido_al_reembolsar_no_pierde_el_evento(bus, buy):
    import httpx
    from harness import API, bearer
    p = buy().reserve().approve().becomes("confirmed")
    compose("stop", "kafka")
    try:
        assert httpx.post(f"{API}/{p.id}/cancel", headers=bearer(), timeout=60).json()["status"] == "refunded"
        time.sleep(5)
    finally:
        compose("up", "-d", "--wait", "kafka")
    bus.wait("order.refunded", p.id, 60)


def test_b15_arrancar_sin_kafka_no_pierde_la_orden(bus, buy):
    compose("stop", "booking", "kafka")
    try:
        compose("up", "-d", "--no-deps", "booking")
        until(healthy, 120, "booking sano sin Kafka")
        p = buy()
    finally:
        compose("up", "-d", "--wait", "kafka")
    bus.wait("order.created", p.id, 60)
    until(booking_consuming, 120, "booking vuelve a leer de Kafka")
    p.reserve()


def test_b16_cancelar_no_quita_la_silla_a_quien_la_tomo_despues(bus, buy):
    show = new_showtime()
    old = buy(seats=["F1"], showtime=show).reserve()
    compose("exec", "-T", "redis", "redis-cli", "del", f"seat:hold:{show}:F1")  # la retención venció
    buy(seats=["F1"], showtime=show, who="beto")
    old.decline().becomes("cancelled")
    time.sleep(2)
    assert post_purchase("portero", selected_seats=["F1"], showtime_id=show).status_code == 409


def test_b17_los_eventos_de_una_compra_llevan_su_id_como_clave(bus, buy):
    p = buy().reserve().approve().becomes("confirmed")
    bus.wait("purchase.confirmed", p.id)
    for topic in ("order.created", "payment.initiated", "purchase.confirmed"):
        assert set(bus.keys_of(topic, p.id)) == {str(p.id).encode()}, topic


def test_b18_evento_que_no_cumple_su_schema_se_aparta_sin_tocar_la_compra(bus, buy):
    p = buy()
    negative = {"order_id": p.id, "movie_id": 2, "quantity": 1, "remaining": -1, "user_id": 7,
                "user_email": "ana@example.com"}
    bus.send("inventory.reserved", negative)
    until(lambda: [e for t, e in bus.seen if t == "inventory.reserved.dlq" and e["original_payload"] == negative],
          20, "mensaje en inventory.reserved.dlq")
    assert "remaining" in [e for t, e in bus.seen if t == "inventory.reserved.dlq"][-1]["error"]
    assert not bus.events("payment.initiated", p.id) and status(p.id) == "pending"


def test_b20_un_tropiezo_de_catalog_no_frena_la_compra(buy, neighbours):
    """catalog responde 503 dos veces: booking reintenta con espera al azar y la compra sale."""
    show = new_showtime()
    neighbours.stumbles[show] = 2
    p = buy(seats=["A1"], showtime=show)
    assert status(p.id) == "pending"
    assert neighbours.showtime_calls[show] >= 3


def test_b19_la_traza_de_la_compra_sigue_por_http_y_kafka(bus, buy):
    """El id de la petición vuelve en X-Request-Id y sale con order.created; un evento que llega con su traza la
    continúa en lo que booking publica después."""
    compra, inventario = "4bf92f3577b34da6a3ce929d0e0e4736", "0af7651916cd43dd8448eb211c80319c"
    p = buy(headers={"traceparent": f"00-{compra}-00f067aa0ba902b7-01"})
    assert p.response_headers["X-Request-Id"] == compra
    bus.wait("order.created", p.id)
    assert compra in bus.headers_of("order.created", p.id)[0]["traceparent"]

    p.reserve(headers={"traceparent": f"00-{inventario}-b7ad6b7169203331-01"})
    assert inventario in bus.headers_of("payment.initiated", p.id)[0]["traceparent"]
