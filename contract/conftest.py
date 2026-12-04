from pathlib import Path

import pytest
from harness import USERS, Bus, Neighbours, Purchase, compose, healthy, sql, until


@pytest.fixture(scope="session")
def neighbours():
    return Neighbours()


@pytest.fixture(scope="session")
def bus(neighbours):
    compose("down", "-v", "--remove-orphans")
    try:
        compose("up", "-d", "--wait", "kafka", "postgres", "redis")
        bus = Bus()
        compose("up", "-d", "booking")
        until(healthy, 90, "booking sano")
        for name, uid in USERS.items():
            bus.send("user.registered", {"id": uid, "email": f"{name}@example.com", "first_name": name.title(),
                                         "last_name": "Ñáñez", "phone": "3000000000",
                                         "role": "scanner" if name == "portero" else "customer"})
        bus.send("movie.created", {"movie_id": 2, "title": "Los Domingos", "genre": "Familia", "duration": 150,
                                   "rating": "PG-13", "price": 20000.0, "available_tickets": 900, "max_capacity": 900})
        until(lambda: sql("SELECT (SELECT count(*) FROM users) + (SELECT count(*) FROM movies)")[0][0] == 4,
              40, "usuarios y película sincronizados")
        yield bus
        bus.alive = False
    finally:
        logs = compose("logs", "--no-color", "booking", check=False)
        (Path(__file__).parent / "ultima-ejecucion.log").write_text(logs)
        compose("down", "-v", check=False)


@pytest.fixture
def buy(bus):
    return lambda **kw: Purchase(bus, **kw)
