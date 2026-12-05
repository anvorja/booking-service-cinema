# Pruebas de contrato de booking

Prueban booking **desde fuera** (Kafka, HTTP y su base). La suite simula inventory, payment y catalog, y no importa
código del servicio: sirve igual para la versión en Java y para la de Python.

| Archivo | Qué cubre |
|---|---|
| `test_saga.py` | B01–B20: la compra paso a paso, sillas, mensajes rotos, Kafka caído, clave y traza de los eventos, y reintentos a catalog |
| `test_http.py` | Rutas que usan la web, el escáner, admin, user y catalog |
| `test_relevo.py` | Cambiar entre Python y Java con compras a medias |

```bash
# Desde booking-service-cinema
docker build -t booking-service-cinema:contract .
pip install -r contract/requirements.txt
cd contract && pytest
```

- Usan contenedores y puertos propios: no tocan el entorno de desarrollo.
- `BOOKING_IMAGE=otra-imagen pytest` prueba otra versión de booking.
- `test_relevo.py` necesita también la versión en Python:
  `docker build -t booking-service-cinema:python https://github.com/anvorja/booking-service-cinema.git#python`
- Si algo falla, los logs quedan en `contract/ultima-ejecucion.log`.
- `schemas/` es una copia de los esquemas de `kafka-schemas-cinema`: si cambian allí, cópialos aquí.
