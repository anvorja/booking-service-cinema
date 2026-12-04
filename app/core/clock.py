# app/core/clock.py — la hora de los cines. Los contenedores corren en UTC.
from datetime import date, datetime, time
from zoneinfo import ZoneInfo

CINEMA_ZONE = ZoneInfo("America/Bogota")


def cinema_now() -> datetime:
    return datetime.now(CINEMA_ZONE)


def showtime_start(show_date: date, show_time: str | None) -> datetime:
    """Cuándo empieza la función. Sin hora (o con una ilegible) se toma el final del día."""
    try:
        start = time.fromisoformat((show_time or "").zfill(5))
    except ValueError:
        start = time.max
    return datetime.combine(show_date, start, CINEMA_ZONE)
