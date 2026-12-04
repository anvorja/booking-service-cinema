"""Cambio de versión: de Python a Java y de vuelta, sobre la misma base, el mismo Redis y el mismo grupo de Kafka."""
import os
import subprocess

import pytest
from harness import HERE, Purchase, compose, healthy, sql, until

PYTHON, JAVA = "booking-service-cinema:python", "booking-service-cinema:contract"


def switch(image: str) -> None:
    compose("stop", "booking")
    # Al recrear el contenedor se pierden sus registros: se guardan antes.
    with open(HERE / "relevo.log", "a") as log:
        log.write(compose("logs", "--no-color", "booking", check=False))
    os.environ["BOOKING_IMAGE"] = image
    compose("up", "-d", "--no-deps", "booking")
    until(healthy, 90, f"{image} sano")


@pytest.fixture
def versions(bus):
    for image in (PYTHON, JAVA):
        if subprocess.run(["docker", "image", "inspect", image], capture_output=True).returncode:
            pytest.skip(f"Falta la imagen {image}")
    original = os.environ.get("BOOKING_IMAGE", JAVA)
    yield
    switch(original)


@pytest.mark.parametrize("old, new", [(PYTHON, JAVA), (JAVA, PYTHON)], ids=["python-a-java", "java-a-python"])
def test_el_relevo_no_pierde_compras(bus, versions, old, new):
    """La versión nueva termina las compras que la vieja dejó a medias."""
    switch(old)
    created, charged, paid = (Purchase(bus, seats=["A1"]) for _ in range(3))
    charged.reserve()
    paid.reserve().approve().becomes("confirmed")
    switch(new)
    created.reserve().approve().becomes("confirmed", 60)
    charged.approve().becomes("confirmed", 60)
    for purchase in (created, charged, paid):
        assert sql("SELECT seat_number, status::text FROM tickets WHERE purchase_id = %s", purchase.id) == [("A1", "ACTIVE")]
        assert len(bus.events("purchase.confirmed", purchase.id)) == 1
