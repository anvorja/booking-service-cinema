# app/services/booking.py
import asyncio
import json
import logging
import secrets
import string
from datetime import date as date_type, datetime, timedelta, timezone
from typing import Any, List

import httpx
from fastapi import HTTPException, status
from sqlalchemy import func, text
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.core.clock import cinema_now, showtime_start
from app.core.config import settings
from app.core import redis_client, circuit_breaker
from app.core.redis_client import hold_seat, reassign_hold, release_seats_for_order, inventory_was_reserved
from app.kafka.producer import enqueue, notify
from app.models.movie import Movie
from app.models.purchase import Purchase, PurchaseLine, PurchaseLineKind, Ticket, PurchaseStatus, TicketStatus
from app.models.user import User
from app.schemas.purchase import PurchaseCreate
from app.services.pricing import quote_for

_PENDING_PAYMENT_PREFIX = "booking:pending-payment:"
# Debe quedar por debajo de PAYMENT_RETRY_INTERVAL_SECONDS pero con margen —
# es la última defensa contra el reconciliador disparando dos intentos casi
# a la vez si su propio loop (que duerme ese mismo intervalo) tiene jitter.
_PAYMENT_IN_FLIGHT_GUARD_SECONDS = 50

logger = logging.getLogger(__name__)


def _generate_ticket_code() -> str:
    chars = string.ascii_uppercase + string.digits
    random_part = "".join(secrets.choice(chars) for _ in range(7))
    return f"CINE-{random_part}"


async def _fetch_seat_map(movie_id: int, showtime_id: int) -> dict | None:
    """
    Consulta el mapa de asientos en catalog-service.
    Retorna el dict del seat map o None si el showtime no tiene template asignado.
    Lanza HTTPException en error de red o si el showtime no existe.
    """
    url = f"{settings.CATALOG_SERVICE_URL}/api/v1/movies/{movie_id}/showtimes/{showtime_id}/seats"
    last_exc: Exception | None = None
    for attempt in range(3):
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                resp = await client.get(url)
            if resp.status_code == 404:
                # Puede ser showtime inexistente o sin template — devolver None
                return None
            resp.raise_for_status()
            return resp.json()
        except HTTPException:
            raise
        except httpx.TransportError as e:
            last_exc = e
            if attempt < 2:
                await asyncio.sleep(1.0 * (2 ** attempt))
            continue
        except Exception as e:
            last_exc = e
            break

    logger.error(
        "Error consultando seat map | movie_id=%s showtime_id=%s error=%s",
        movie_id, showtime_id, last_exc,
    )
    raise HTTPException(
        status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
        detail="No se pudo verificar el mapa de asientos de la función.",
    )


async def _validate_and_hold_seats(
    movie_id: int,
    showtime_id: int,
    order_id: int,
    selected_seats: list[str],
) -> None:
    """
    Valida que todos los asientos estén disponibles y adquiere sus holds Redis.
    Lanza HTTPException 409 si algún asiento no está disponible o ya fue tomado.
    """
    seat_map = await _fetch_seat_map(movie_id, showtime_id)

    if seat_map is not None:
        # Validar contra el template de sala si existe
        seat_status: dict[str, str] = {}
        for row in seat_map.get("rows", []):
            for s in row.get("seats", []):
                seat_status[s["code"]] = s["status"]

        for code in selected_seats:
            st = seat_status.get(code)
            if st is None:
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST,
                    detail=f"El asiento {code} no existe en esta sala.",
                )
            if st != "available":
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"El asiento {code} no está disponible (estado: {st}). Selecciona otro.",
                )
    # Si no hay template de sala, se omite la validación del mapa pero los holds
    # Redis se aplican igual para prevenir doble reserva concurrente.

    # Adquirir holds uno a uno — SETNX atómico
    acquired: list[str] = []
    for code in selected_seats:
        if hold_seat(showtime_id, code, order_id):
            acquired.append(code)
        else:
            # Otro usuario tomó el asiento — liberar los que ya adquirimos
            release_seats_for_order(showtime_id, acquired, order_id)
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"El asiento {code} acaba de ser reservado por otro usuario. Selecciona otro.",
            )


async def _fetch_showtime(movie_id: int, showtime_id: int) -> dict:
    """
    Valida que el showtime exista en catalog-service y pertenezca al movie_id indicado.
    Retorna el dict del showtime (id, show_date, show_time, available_tickets, capacity).
    Lanza HTTPException si no existe o no tiene disponibilidad.
    """
    url = f"{settings.CATALOG_SERVICE_URL}/api/v1/movies/{movie_id}/showtimes/{showtime_id}"
    last_exc: Exception | None = None
    for attempt in range(3):
        try:
            async with httpx.AsyncClient(timeout=15.0) as client:
                resp = await client.get(url)
            if resp.status_code == 404:
                raise HTTPException(
                    status_code=status.HTTP_404_NOT_FOUND,
                    detail="La función seleccionada no existe o no está disponible.",
                )
            resp.raise_for_status()
            return resp.json()
        except HTTPException:
            raise
        except httpx.TransportError as e:
            last_exc = e
            if attempt < 2:
                await asyncio.sleep(1.0 * (2 ** attempt))
            continue
        except Exception as e:
            last_exc = e
            break

    logger.error(
        "Error validating showtime | movie_id=%s showtime_id=%s error=%s",
        movie_id, showtime_id, last_exc,
    )
    raise HTTPException(
        status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
        detail="No se pudo verificar la disponibilidad de la función.",
    )


async def _derive_showtime_id(
    movie_id: int,
    show_date: date_type,
    show_time: str,
) -> int | None:
    """
    Consulta el catálogo para encontrar el showtime_id que coincide con
    movie_id + show_date + show_time.  Útil como fallback cuando el cliente
    no envió showtime_id (e.g., por pérdida de estado de navegación).
    Retorna None si no se encuentra o si el catálogo no está disponible.
    """
    url = f"{settings.CATALOG_SERVICE_URL}/api/v1/movies/{movie_id}/showtimes"
    try:
        async with httpx.AsyncClient(timeout=8.0) as client:
            resp = await client.get(url, params={
                "start_date": show_date.isoformat(),
                "end_date": show_date.isoformat(),
            })
        if resp.status_code != 200:
            return None
        showtimes = resp.json()
        matched = next(
            (st for st in showtimes if st.get("show_time") == show_time),
            None,
        )
        if matched:
            derived_id = matched.get("id")
            logger.info(
                "showtime_id auto-derivado | movie_id=%s show_date=%s show_time=%s → showtime_id=%s",
                movie_id, show_date, show_time, derived_id,
            )
            return derived_id
        logger.warning(
            "No se pudo auto-derivar showtime_id | movie_id=%s show_date=%s show_time=%s — "
            "showtimes disponibles: %s",
            movie_id, show_date, show_time,
            [(st.get("id"), st.get("show_time")) for st in showtimes],
        )
        return None
    except Exception as exc:
        logger.warning("Error en auto-derivación de showtime_id: %s", exc)
        return None


def _previous_attempt(db: Session, user_id: int, key: str) -> Purchase | None:
    """La compra que ya creó este mismo intento. Si otra copia aún la está creando, la espera."""
    db.execute(text("SELECT pg_advisory_xact_lock(72005, hashtext(:attempt))"), {"attempt": f"{user_id}:{key}"})
    purchase = db.query(Purchase).filter(Purchase.user_id == user_id, Purchase.idempotency_key == key).first()
    if purchase and purchase.status in (PurchaseStatus.CANCELLED, PurchaseStatus.REFUNDED):
        purchase.idempotency_key = None  # ya no sirve: se compra de nuevo
        db.flush()
        return None
    return purchase


async def create_purchase(
    db: Session, user_id: int, purchase_data: PurchaseCreate, idempotency_key: str | None = None,
) -> Purchase:
    """
    Crea una compra en estado PENDING y deja el contexto de pago
    en Redis para que el saga continúe por eventos.
    """
    if idempotency_key and (previous := _previous_attempt(db, user_id, idempotency_key)):
        return previous

    if not redis_client.is_available():
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="No podemos procesar compras en este momento. Intenta de nuevo en unos minutos.",
        )

    movie = db.query(Movie).filter(
        Movie.id == purchase_data.movie_id,
        Movie.is_active == True,
    ).first()

    if not movie:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Movie not found or not available")

    # Resolver showtime_id: usar el que envió el cliente o derivarlo del catálogo
    # cuando el cliente no lo envió pero sí tiene show_date + show_time.
    effective_showtime_id: int | None = purchase_data.showtime_id
    if not effective_showtime_id and purchase_data.show_date and purchase_data.show_time:
        effective_showtime_id = await _derive_showtime_id(
            purchase_data.movie_id,
            purchase_data.show_date,
            purchase_data.show_time,
        )

    # Si se especifica un showtime, validar disponibilidad a nivel de función
    showtime_data: dict | None = None
    if effective_showtime_id:
        showtime_data = await _fetch_showtime(purchase_data.movie_id, effective_showtime_id)
        showtime_available = showtime_data.get("available_tickets", 0)
        if showtime_available < purchase_data.quantity:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Solo quedan {showtime_available} boletos disponibles para esa función.",
            )
    elif not movie.can_purchase(purchase_data.quantity):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Only {movie.available_tickets} tickets available",
        )

    # Se comprueba aquí y no solo en la cartelera: la persona pudo dejar la página abierta.
    raw_date = showtime_data.get("show_date") if showtime_data else purchase_data.show_date
    if raw_date:
        starts_at = showtime_start(
            date_type.fromisoformat(raw_date) if isinstance(raw_date, str) else raw_date,
            showtime_data.get("show_time") if showtime_data else purchase_data.show_time,
        )
        if starts_at <= cinema_now():
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Esta función ya empezó. Elige otra.",
            )

    # El total lo decide el backend (boletas General/Preferencial + comida +
    # valor por servicio); el frontend nunca envía montos.
    quote = quote_for(
        db,
        movie_price=movie.price,
        quantity=purchase_data.quantity,
        selected_seats=purchase_data.selected_seats,
        selection=purchase_data.concession_selection,
    )
    total_amount = float(quote.total)

    user = db.query(User).filter(User.id == user_id, User.is_active == True).first()
    if not user:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="User not found")

    preview_tickets = _build_ticket_preview(db, purchase_data.quantity, purchase_data.selected_seats)

    # Validar y retener asientos si se especificaron
    # IMPORTANTE: esto debe ocurrir ANTES de crear la compra en DB para que el order_id no
    # quede persistido si los holds fallan. Usamos un order_id temporal basado en user+time
    # y luego los confirmamos con el order_id real tras el flush.
    if purchase_data.selected_seats and effective_showtime_id:
        # Las sillas ya vendidas (tickets ACTIVE/USED de esta función) se
        # rechazan aquí, antes de cobrar: el mapa de catalog y los holds de
        # Redis no saben qué se vendió, y sin esto la persona pagaba una silla
        # ocupada y luego había que reembolsarle.
        sold = sorted(
            seat for (seat,) in db.query(Ticket.seat_number).filter(
                Ticket.showtime_id == effective_showtime_id,
                Ticket.seat_number.in_(purchase_data.selected_seats),
                Ticket.status.in_([TicketStatus.ACTIVE, TicketStatus.USED]),
            )
        )
        if sold:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"{'La silla' if len(sold) == 1 else 'Las sillas'} {', '.join(sold)} ya "
                       f"{'está vendida. Elige otra' if len(sold) == 1 else 'están vendidas. Elige otras'}.",
            )

        # Pre-validación: consultamos el mapa y adquirimos holds con order_id=0 (placeholder)
        # Los holds se reasignarán al order_id real si la DB confirma la compra.
        # Para atomicidad práctica usamos un ID temporal negativo que no puede chocar.
        import time as _time
        _tmp_order_id = -(int(_time.time() * 1000) % 2**30)
        await _validate_and_hold_seats(
            purchase_data.movie_id,
            effective_showtime_id,
            _tmp_order_id,
            purchase_data.selected_seats,
        )
    else:
        _tmp_order_id = None

    created_id: int | None = None

    def _hold_owners() -> list[int]:
        return [o for o in (_tmp_order_id, created_id) if o is not None]

    stored_payment_info = _build_pending_payment_info()

    # Resolve show_date/show_time/theater: prefer showtime entity values over free-form fields
    resolved_show_date = purchase_data.show_date
    resolved_show_time = purchase_data.show_time
    resolved_theater_name: str | None = None
    resolved_theater_location: str | None = None
    resolved_show_format: str | None = None
    if showtime_data:
        raw_date = showtime_data.get("show_date")
        if raw_date:
            resolved_show_date = (
                date_type.fromisoformat(raw_date) if isinstance(raw_date, str) else raw_date
            )
        resolved_show_time = showtime_data.get("show_time") or resolved_show_time
        resolved_theater_name = showtime_data.get("theater_name")
        resolved_theater_location = showtime_data.get("theater_location")
        raw_format = showtime_data.get("format")
        if raw_format:
            resolved_show_format = raw_format

    try:
        purchase = Purchase(
            user_id=user_id,
            movie_id=purchase_data.movie_id,
            quantity=purchase_data.quantity,
            total_amount=total_amount,
            status=PurchaseStatus.PENDING,
            payment_info=stored_payment_info,
            show_date=resolved_show_date,
            show_time=resolved_show_time,
            showtime_id=effective_showtime_id,
            idempotency_key=idempotency_key,
            lines=[
                PurchaseLine(
                    kind=PurchaseLineKind(line.kind),
                    code=line.code,
                    description=line.description,
                    unit_price=line.unit_price,
                    quantity=line.quantity,
                    line_total=line.line_total,
                )
                for line in quote.lines
            ],
        )
        db.add(purchase)
        db.flush()
        created_id = purchase.id

        # Reasignar holds al order_id real — usa SET atómico (sin soltar la clave)
        # para evitar la ventana de carrera que existía entre release_seat + hold_seat.
        if purchase_data.selected_seats and effective_showtime_id and _tmp_order_id is not None:
            for code in purchase_data.selected_seats:
                reassign_hold(effective_showtime_id, code, purchase.id)

        _store_pending_payment_context(
            order_id=purchase.id,
            purchase_data=purchase_data,
            movie=movie,
            user=user,
            total_amount=total_amount,
            created_at_iso=(
                purchase.created_at.isoformat()
                if purchase.created_at
                else _utcnow_iso()
            ),
            preview_tickets=preview_tickets,
            resolved_show_date=resolved_show_date,
            resolved_show_time=resolved_show_time,
            resolved_theater_name=resolved_theater_name,
            resolved_theater_location=resolved_theater_location,
            resolved_show_format=resolved_show_format,
            effective_showtime_id=effective_showtime_id,
        )
        order_created = {
            "order_id": purchase.id,
            "user_id": user.id,
            "user_email": user.email,
            "movie_id": purchase.movie_id,
            "quantity": purchase.quantity,
        }
        if purchase.showtime_id is not None:
            order_created["showtime_id"] = purchase.showtime_id
        enqueue(db, "order.created", order_created)
        db.commit()
        notify()
        db.refresh(purchase)
        return purchase

    except HTTPException:
        db.rollback()
        _delete_pending_payment_context(created_id)
        # Liberar holds si la DB falló después de haberlos reasignado
        if purchase_data.selected_seats and effective_showtime_id:
            release_seats_for_order(effective_showtime_id, purchase_data.selected_seats, *_hold_owners())
        raise
    except Exception as e:
        db.rollback()
        _delete_pending_payment_context(created_id)
        # Liberar holds si la DB falló
        if purchase_data.selected_seats and effective_showtime_id:
            release_seats_for_order(effective_showtime_id, purchase_data.selected_seats, *_hold_owners())
        logger.error("DB error creating purchase: %s", e)
        raise HTTPException(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            detail="Error processing purchase",
        )


def _pending_payment_key(order_id: int) -> str:
    return f"{_PENDING_PAYMENT_PREFIX}{order_id}"


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


def _utcnow_iso() -> str:
    return _utcnow().isoformat()


def _parse_iso_datetime(value: str | None) -> datetime | None:
    if not value:
        return None
    try:
        dt = datetime.fromisoformat(value)
        if dt.tzinfo is None:
            return dt.replace(tzinfo=timezone.utc)
        return dt.astimezone(timezone.utc)
    except Exception:
        return None


def _build_ticket_preview(
    db: Session,
    quantity: int,
    selected_seats: list[str] | None = None,
) -> List[dict[str, str]]:
    tickets: List[dict[str, str]] = []
    for i in range(quantity):
        code = _generate_ticket_code()
        while db.query(Ticket).filter(Ticket.ticket_code == code).first():
            code = _generate_ticket_code()
        seat = selected_seats[i] if selected_seats else f"GENERAL-{i + 1}"
        tickets.append({"code": code, "seat": seat, "status": "ACTIVE"})
    return tickets


def _build_pending_payment_info() -> dict[str, Any]:
    # La persona elige el medio (tarjeta, PSE, Nequi…) dentro de Wompi: aquí
    # nunca llegan datos de pago.
    return {
        "payment_method": "wompi",
        "status": "pending_inventory",
    }


def _store_pending_payment_context(
    order_id: int,
    purchase_data: PurchaseCreate,
    movie: Movie,
    user: User,
    total_amount: float,
    created_at_iso: str | None,
    preview_tickets: List[dict[str, str]],
    resolved_show_date=None,
    resolved_show_time: str | None = None,
    resolved_theater_name: str | None = None,
    resolved_theater_location: str | None = None,
    resolved_show_format: str | None = None,
    effective_showtime_id: int | None = None,
) -> None:
    client = redis_client._get_client()
    if client is None:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Redis no disponible para guardar el contexto del pago.",
        )

    payment_request = {"flow": "wompi", "payload": {"amount": total_amount}}

    context = {
        "state": "awaiting_inventory",
        "created_at": created_at_iso or _utcnow_iso(),
        "updated_at": _utcnow_iso(),
        "attempts": 0,
        "payment_request": payment_request,
        "event_context": {
            "order_id": order_id,
            "user_id": user.id,
            "user_email": user.email,
            "customer_name": user.full_name,
            "movie_id": movie.id,
            "movie_title": movie.title,
            "movie_genre": movie.genre,
            "movie_duration": movie.duration,
            "movie_rating": movie.rating,
            "quantity": purchase_data.quantity,
            "total_amount": total_amount,
            "purchase_created_at": created_at_iso,
            "show_date": (
                resolved_show_date.isoformat()
                if hasattr(resolved_show_date, "isoformat")
                else resolved_show_date
            ),
            "show_time": resolved_show_time,
            "showtime_id": effective_showtime_id if effective_showtime_id is not None else purchase_data.showtime_id,
            "theater_name": resolved_theater_name,
            "theater_location": resolved_theater_location,
            "show_format": resolved_show_format,
            "tickets": preview_tickets,
        },
    }
    client.setex(_pending_payment_key(order_id), settings.pending_context_ttl_seconds, json.dumps(context))


def _load_pending_payment_context(order_id: int) -> dict[str, Any] | None:
    client = redis_client._get_client()
    if client is None:
        return None
    raw = client.get(_pending_payment_key(order_id))
    return json.loads(raw) if raw else None


def _save_pending_payment_context(order_id: int, context: dict[str, Any]) -> None:
    client = redis_client._get_client()
    if client is None:
        return
    context["updated_at"] = _utcnow_iso()
    client.setex(_pending_payment_key(order_id), settings.pending_context_ttl_seconds, json.dumps(context))


def _update_pending_payment_context(order_id: int, **updates: Any) -> dict[str, Any] | None:
    context = _load_pending_payment_context(order_id)
    if context is None:
        return None
    context.update(updates)
    _save_pending_payment_context(order_id, context)
    return context


def _delete_pending_payment_context(order_id: int | None) -> None:
    if order_id is None:
        return
    client = redis_client._get_client()
    if client is None:
        return
    client.delete(_pending_payment_key(order_id))


def _set_purchase_payment_state(db: Session, purchase: Purchase, status_value: str, **extra: Any) -> None:
    payment_info = dict(purchase.payment_info or {})
    payment_info["status"] = status_value
    payment_info.update(extra)
    purchase.payment_info = payment_info
    db.add(purchase)


def _lock_purchase(db: Session, order_id: int) -> Purchase | None:
    """
    La compra, bloqueada hasta el commit: otra copia del servicio puede estar cambiándola.
    No hacer await con la compra bloqueada: quien la espere detendría a este mismo proceso.
    """
    return db.query(Purchase).filter(Purchase.id == order_id).with_for_update().first()


async def trigger_payment_for_order(db_factory, order_id: int) -> None:
    context = _load_pending_payment_context(order_id)
    if context is None:
        logger.error("Pending payment context not found | order_id=%s", order_id)
        await mark_purchase_cancelled(
            db_factory,
            order_id=order_id,
            reason="No se encontró el contexto temporal del pago.",
            release_inventory=True,
        )
        return

    attempts = int(context.get("attempts", 0))
    last_attempt_at = _parse_iso_datetime(context.get("last_attempt_at"))
    if last_attempt_at and (_utcnow() - last_attempt_at).total_seconds() < _PAYMENT_IN_FLIGHT_GUARD_SECONDS:
        logger.info("Payment initiation already in flight | order_id=%s", order_id)
        return

    next_attempt = attempts + 1
    payment_request = context["payment_request"]
    attempt = {"attempts": next_attempt, "last_attempt_at": _utcnow_iso()}
    try:
        with db_factory() as db:
            purchase = _lock_purchase(db, order_id)
            if not purchase or purchase.status != PurchaseStatus.PENDING:
                return
            # El enlace de Wompi vence a la misma hora en todos los reintentos: el
            # cobro es uno solo (payment-service lo reutiliza por order_id).
            expires_at = (
                context.get("payment_expires_at")
                or (purchase.payment_info or {}).get("payment_expires_at")
                or (_utcnow() + timedelta(seconds=settings.PAYMENT_CHECKOUT_TTL_SECONDS)).isoformat()
            )
            _set_purchase_payment_state(
                db, purchase, "awaiting_payment_result", payment_attempts=next_attempt, payment_expires_at=expires_at,
            )
            enqueue(db, "payment.initiated", {
                "flow": payment_request["flow"],
                **payment_request["payload"],
                "expires_at": expires_at,
                "order_context": context["event_context"],
            })
            db.commit()
    except Exception as exc:
        logger.error("No se pudo pedir el cobro | order_id=%s | error=%s", order_id, exc)
        _update_pending_payment_context(
            order_id, state="payment_retry", last_error="No fue posible publicar el evento de pago.", **attempt,
        )
        return
    notify()
    # Se anota después de guardar: si el servicio muere antes, el cobro se vuelve a pedir en vez de darse por pedido.
    _update_pending_payment_context(
        order_id, state="awaiting_payment_result", last_error=None, payment_expires_at=expires_at, **attempt,
    )


async def mark_purchase_cancelled(
    db_factory,
    order_id: int,
    reason: str,
    release_inventory: bool,
) -> None:
    with db_factory() as db:
        purchase = _lock_purchase(db, order_id)
        if not purchase or purchase.status != PurchaseStatus.PENDING:
            return

        _set_purchase_payment_state(db, purchase, "failed", failure_reason=reason)
        purchase.status = PurchaseStatus.CANCELLED
        showtime_id = purchase.showtime_id
        if release_inventory:
            enqueue(db, "inventory.release", {
                "order_id": order_id,
                "movie_id": purchase.movie_id,
                "quantity": purchase.quantity,
            })
        db.commit()
    notify()

    # Liberar holds Redis si hay contexto de pago con asientos retenidos
    context = _load_pending_payment_context(order_id)
    if context:
        ec = context.get("event_context", {})
        ctx_showtime_id = ec.get("showtime_id") or showtime_id
        seats = [
            t["seat"] for t in ec.get("tickets", [])
            if t.get("seat") and not t["seat"].startswith("GENERAL-")
        ]
        if ctx_showtime_id and seats:
            release_seats_for_order(ctx_showtime_id, seats, order_id)

    _delete_pending_payment_context(order_id)


async def confirm_purchase_from_payment(db_factory, payload: dict[str, Any]) -> None:
    order_id = payload.get("order_id")
    if not order_id:
        logger.warning("payment.success sin order_id: %s", payload)
        return

    with db_factory() as db:
        purchase = db.query(Purchase).filter(Purchase.id == order_id).first()
        if not purchase:
            logger.warning("payment.success para compra inexistente | order_id=%s", order_id)
            return
        if purchase.status == PurchaseStatus.CONFIRMED:
            logger.info("payment.success duplicado ignorado | order_id=%s", order_id)
            return
        if purchase.status != PurchaseStatus.PENDING:
            # La persona pagó una compra que ya se canceló (p. ej. el pago
            # llegó después del margen de espera): se le devuelve el dinero.
            logger.warning("payment.success fuera de secuencia | order_id=%s status=%s", order_id, purchase.status.value)
            late = True
        else:
            late = False
    if late:
        await refund_uncollectable_payment(db_factory, order_id, "El pago llegó cuando la compra ya estaba cancelada.")
        return

    with db_factory() as db:
        purchase = _lock_purchase(db, order_id)
        if not purchase or purchase.status != PurchaseStatus.PENDING:
            return

        # Guard against double-booking: check for already-confirmed tickets on the same seats.
        # Works with or without showtime_id — falls back to (movie_id, show_date, show_time) match.
        incoming_seats = [
            t["seat"] for t in payload.get("tickets", [])
            if not t["seat"].startswith("GENERAL-")
        ]
        if incoming_seats:
            if purchase.showtime_id:
                conflict_q = db.query(Ticket).join(
                    Purchase, Ticket.purchase_id == Purchase.id
                ).filter(
                    Ticket.showtime_id == purchase.showtime_id,
                    Ticket.seat_number.in_(incoming_seats),
                    Ticket.status.in_([TicketStatus.ACTIVE, TicketStatus.USED]),
                    Ticket.purchase_id != purchase.id,
                )
            else:
                # sin showtime_id: comparar por película + fecha + hora
                conflict_q = db.query(Ticket).join(
                    Purchase, Ticket.purchase_id == Purchase.id
                ).filter(
                    Purchase.movie_id == purchase.movie_id,
                    Purchase.show_date == purchase.show_date,
                    Purchase.show_time == purchase.show_time,
                    Purchase.status == PurchaseStatus.CONFIRMED,
                    Ticket.seat_number.in_(incoming_seats),
                    Ticket.status.in_([TicketStatus.ACTIVE, TicketStatus.USED]),
                    Ticket.purchase_id != purchase.id,
                )
            conflict = conflict_q.first()
            if conflict:
                logger.error(
                    "DOUBLE-BOOKING DETECTADO | order_id=%s showtime_id=%s seat=%s "
                    "conflicting_purchase=%s — cancelando compra",
                    order_id, purchase.showtime_id, conflict.seat_number, conflict.purchase_id,
                )
                db.close()
                await mark_purchase_cancelled(
                    db_factory,
                    order_id=order_id,
                    reason=f"El asiento {conflict.seat_number} ya fue vendido a otra persona.",
                    release_inventory=True,
                )
                await refund_uncollectable_payment(db_factory, order_id, "Doble venta del asiento: se devuelve el pago.")
                return

        existing_codes = {ticket.ticket_code for ticket in purchase.tickets}
        created_seats: list[str] = []
        for ticket_payload in payload.get("tickets", []):
            if ticket_payload["code"] in existing_codes:
                continue
            db.add(
                Ticket(
                    purchase_id=purchase.id,
                    ticket_code=ticket_payload["code"],
                    seat_number=ticket_payload["seat"],
                    showtime_id=purchase.showtime_id,
                    status=TicketStatus.ACTIVE,
                )
            )
            created_seats.append(ticket_payload["seat"])

        db.query(Movie).filter(Movie.id == purchase.movie_id).update(
            {Movie.available_tickets: func.greatest(Movie.available_tickets - purchase.quantity, 0)},
            synchronize_session=False,
        )

        _set_purchase_payment_state(
            db,
            purchase,
            "approved",
            transaction_id=payload.get("transaction_id"),
            payment_reference=payload.get("payment_reference"),
            payment_method_type=payload.get("payment_method_type"),
            last_four=payload.get("payment_last_four", "****"),
            payment_attempts=(purchase.payment_info or {}).get("payment_attempts"),
        )
        purchase.status = PurchaseStatus.CONFIRMED
        showtime_id_for_release = purchase.showtime_id
        # notification-service escucha purchase.confirmed (no payment.success) para
        # no enviar correos de compras que se cancelan por doble venta.
        context = (_load_pending_payment_context(order_id) or {}).get("event_context") or payload
        try:
            db.flush()
            enqueue(db, "purchase.confirmed", {
                **context,
                "order_id":          order_id,
                "transaction_id":    payload.get("transaction_id"),
                "payment_last_four": payload.get("payment_last_four", "****"),
                "tickets": [
                    {"code": t.ticket_code, "seat": t.seat_number, "status": "ACTIVE"}
                    for t in db.query(Ticket).filter(Ticket.purchase_id == order_id).order_by(Ticket.id)
                ],
            })
            db.commit()
        except IntegrityError as exc:
            # Última barrera (ix_ticket_showtime_seat): otra compra ya tiene la
            # silla. La persona pagó: se cancela y se le devuelve el dinero, en
            # vez de dejar la compra pendiente con el cobro hecho.
            db.rollback()
            logger.error("DOBLE VENTA al emitir tickets | order_id=%s | %s", order_id, exc.orig)
            conflict_on_insert = True
        else:
            conflict_on_insert = False

    if conflict_on_insert:
        await mark_purchase_cancelled(
            db_factory,
            order_id=order_id,
            reason="Una de tus sillas ya fue vendida a otra persona. Te devolvemos el pago.",
            release_inventory=True,
        )
        await refund_uncollectable_payment(db_factory, order_id, "Doble venta al emitir los tickets.")
        return

    # Liberar holds Redis tras confirmar los tickets en DB
    if showtime_id_for_release and created_seats:
        release_seats_for_order(showtime_id_for_release, created_seats, order_id)

    notify()
    _update_pending_payment_context(order_id, state="payment_succeeded")
    _delete_pending_payment_context(order_id)


async def fail_purchase_from_payment(db_factory, payload: dict[str, Any]) -> None:
    order_id = payload.get("order_id")
    if not order_id:
        logger.warning("payment.failed sin order_id: %s", payload)
        return

    await mark_purchase_cancelled(
        db_factory,
        order_id=order_id,
        reason=payload.get("failure_reason", "Pago rechazado."),
        release_inventory=True,
    )


def _should_release_inventory_for_purchase(purchase: Purchase) -> bool:
    payment_status = (purchase.payment_info or {}).get("status")
    return payment_status in {"payment_initiated", "payment_retry", "awaiting_payment_result", "approved"}


async def reconcile_pending_purchases(db_factory) -> None:
    """Solo una copia del servicio lo hace a la vez."""
    with db_factory() as db:
        if db.scalar(text("SELECT pg_try_advisory_xact_lock(72004003)")):
            await _reconcile(db_factory)


async def _reconcile(db_factory) -> None:
    await _retry_pending_refunds(db_factory)

    now = _utcnow()
    stale_before = now - timedelta(seconds=settings.PAYMENT_FLOW_STALE_SECONDS)
    inventory_timeout_before = now - timedelta(seconds=settings.INVENTORY_DECISION_TIMEOUT_SECONDS)
    retry_before = now - timedelta(seconds=settings.PAYMENT_RETRY_INTERVAL_SECONDS)

    with db_factory() as db:
        pending_purchases = (
            db.query(Purchase)
            .filter(Purchase.status == PurchaseStatus.PENDING)
            .order_by(Purchase.created_at.asc())
            .all()
        )

    for purchase in pending_purchases:
        context = _load_pending_payment_context(purchase.id)
        payment_status = (purchase.payment_info or {}).get("status")
        created_at = purchase.created_at
        if created_at is None:
            created_at_utc = now
        elif created_at.tzinfo is None:
            created_at_utc = created_at.replace(tzinfo=timezone.utc)
        else:
            created_at_utc = created_at.astimezone(timezone.utc)

        if context is None:
            await mark_purchase_cancelled(
                db_factory,
                order_id=purchase.id,
                reason="Se perdió el contexto temporal de la compra pendiente.",
                release_inventory=_should_release_inventory_for_purchase(purchase),
            )
            continue

        state = context.get("state")
        attempts = int(context.get("attempts", 0))
        last_attempt_at = _parse_iso_datetime(context.get("last_attempt_at"))

        if payment_status == "pending_inventory" and created_at_utc < inventory_timeout_before:
            # Before cancelling, check if inventory-service already reserved stock for this
            # order (its Lua script set inv:reservation:order:N in the shared Redis) but
            # booking's consumer missed the inventory.reserved Kafka event (e.g. it restarted
            # with auto_offset_reset=latest while the event was in-flight).
            if inventory_was_reserved(purchase.id):
                logger.info(
                    "Reconciler: inventory was already reserved but event was missed — "
                    "triggering payment directly | order_id=%s",
                    purchase.id,
                )
                await trigger_payment_for_order(db_factory, purchase.id)
            else:
                await mark_purchase_cancelled(
                    db_factory,
                    order_id=purchase.id,
                    reason="No llegó una decisión de inventario a tiempo.",
                    # inventory puede estar reservando justo ahora; si no reservó, no libera nada.
                    release_inventory=True,
                )
            continue

        if state == "payment_retry":
            if attempts >= settings.PAYMENT_MAX_INIT_ATTEMPTS:
                await mark_purchase_cancelled(
                    db_factory,
                    order_id=purchase.id,
                    reason="No se logró iniciar el pago tras varios intentos.",
                    release_inventory=True,
                )
                continue

            if last_attempt_at is None or last_attempt_at < retry_before:
                logger.info(
                    "Retrying pending payment initiation | order_id=%s | attempt=%s",
                    purchase.id,
                    attempts + 1,
                )
                await trigger_payment_for_order(db_factory, purchase.id)
                continue

        # payment.initiated se publicó bien pero nunca llegó payment.success/failed
        # — típicamente porque payment-service estaba dormido (free tier de Render,
        # solo despierta con tráfico HTTP directo, no con mensajes de Kafka
        # esperando) y se perdió sin dejar rastro. Antes esto no se reintentaba
        # nunca: la única salida era el catch-all de PAYMENT_FLOW_STALE_SECONDS
        # (15 min) mucho más tarde de que el frontend ya se hubiera rendido (3 min,
        # ver BookingProvider.tsx). Reintentar re-publica el mismo payment_request
        # guardado — si para entonces payment-service ya despertó, esta vez sí
        # procesa el mensaje.
        #
        # Con Wompi, "sin respuesta" es lo normal mientras la persona paga en el
        # Web Checkout: se espera hasta que venza el enlace más el margen para
        # resultados tardíos. Re-publicar es inofensivo (payment-service
        # reutiliza el cobro por order_id) y cubre un payment-service dormido.
        if state == "awaiting_payment_result":
            payment_expires_at = _parse_iso_datetime(context.get("payment_expires_at"))
            deadline = (payment_expires_at or created_at_utc) + timedelta(
                seconds=settings.PAYMENT_RESULT_GRACE_SECONDS
            )
            if now >= deadline:
                await mark_purchase_cancelled(
                    db_factory,
                    order_id=purchase.id,
                    reason="El pago no se completó a tiempo en Wompi.",
                    release_inventory=True,
                )
                # Si el pago sí se aprobó y el evento se perdió, se devuelve;
                # si nunca se cobró, payment-service responde que no hay nada.
                await refund_uncollectable_payment(db_factory, purchase.id, "Compra cancelada por vencimiento.")
                continue

            if attempts < settings.PAYMENT_MAX_INIT_ATTEMPTS and (
                last_attempt_at is None or last_attempt_at < retry_before
            ):
                logger.info(
                    "Reconciler: re-publicando payment.initiated (idempotente) | order_id=%s | attempt=%s",
                    purchase.id,
                    attempts + 1,
                )
                await trigger_payment_for_order(db_factory, purchase.id)
            continue

        if created_at_utc < stale_before:
            await mark_purchase_cancelled(
                db_factory,
                order_id=purchase.id,
                reason="La compra pendiente excedió el tiempo máximo de reconciliación.",
                release_inventory=_should_release_inventory_for_purchase(purchase),
            )


async def call_refund_service(order_id: int) -> dict:
    """
    Pide a payment-service devolver el dinero de una compra (ruta interna,
    X-Internal-Token). Responde refund_status: "voided" (Wompi anuló la
    transacción con tarjeta), "manual_required" (otro medio: se devuelve desde
    el panel de Wompi) o null (no hubo cobro). Si el servicio falla, lanza
    HTTPException para que la cancelación se aborte.
    """
    if circuit_breaker.is_open():
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Servicio de reembolsos no disponible temporalmente. Intenta de nuevo en unos minutos.",
        )

    try:
        async with httpx.AsyncClient(timeout=15.0) as client:
            resp = await client.post(
                f"{settings.PAYMENT_SERVICE_URL}/internal/refunds",
                json={"order_id": order_id},
                headers={"X-Internal-Token": settings.INTERNAL_SERVICE_TOKEN},
            )
        resp.raise_for_status()
        circuit_breaker.record_success()
        return resp.json()
    except httpx.HTTPStatusError as exc:
        if exc.response.status_code >= 500:
            circuit_breaker.record_failure()
        logger.error("Refund HTTP error: %s", exc)
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail="Error procesando el reembolso. Intenta de nuevo.",
        )
    except Exception as exc:
        circuit_breaker.record_failure()
        logger.error("Refund service unreachable: %s", exc)
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Servicio de reembolsos no disponible. Intenta de nuevo en unos minutos.",
        )


async def refund_uncollectable_payment(db_factory, order_id: int, reason: str) -> None:
    """
    Un pago aprobado para una compra que no se puede entregar: se devuelve.
    Queda anotado antes de pedirlo: si payment-service no responde, el
    reconciliador lo reintenta hasta lograrlo.
    """
    with db_factory() as db:
        purchase = db.get(Purchase, order_id)
        purchase.payment_info = {**(purchase.payment_info or {}), "refund_pending": reason}
        db.commit()
    await _try_pending_refund(db_factory, order_id)


async def _try_pending_refund(db_factory, order_id: int) -> None:
    try:
        result = await call_refund_service(order_id)
    except HTTPException as exc:
        logger.error("Devolución pendiente, se reintentará | order_id=%s | error=%s", order_id, exc.detail)
        return
    with db_factory() as db:
        purchase = db.get(Purchase, order_id)
        info = dict(purchase.payment_info or {})
        reason = info.pop("refund_pending", None)
        info.update(refund_status=result.get("refund_status"), refund_detail=result.get("detail"))
        purchase.payment_info = info
        db.commit()
    logger.info("Devolución resuelta | order_id=%s | motivo=%s | %s", order_id, reason, result.get("refund_status"))


async def _retry_pending_refunds(db_factory) -> None:
    with db_factory() as db:
        pending = [order_id for (order_id,) in db.query(Purchase.id).filter(
            Purchase.status == PurchaseStatus.CANCELLED,
            Purchase.payment_info["refund_pending"].as_string().isnot(None),
        )]
    for order_id in pending:
        await _try_pending_refund(db_factory, order_id)
