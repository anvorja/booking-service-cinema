# booking-service-cinema

Orquestador de la saga de compra: crea la orden, coordina inventario y pago
por eventos, confirma o cancela, y gestiona reembolsos y validación de
boletos.

## Responsabilidad

Dueño de `cinema_booking` — la única base de datos del stack con
migraciones **Alembic** (los demás servicios usan `create_all` de
SQLAlchemy). Además de sus propias tablas (`purchases`, `tickets`),
mantiene copias locales de referencia de `users` y `movies`, sincronizadas
por Kafka desde `auth-service`/`admin-service` — para poder validar una
compra sin llamadas HTTP síncronas a esos servicios.

## Stack

FastAPI + SQLAlchemy 2.0 + Alembic, Postgres, `aiokafka`, `httpx`, puerto
`8004`. Ver `requirements.txt`.

## API

| Método | Ruta | Qué hace |
|---|---|---|
| `POST` | `/api/v1/purchases` | Crea la compra en `PENDING` y publica `order.created` (arranca la saga) |
| `GET` | `/api/v1/purchases` | Historial de compras del usuario autenticado |
| `GET` | `/api/v1/purchases/{id}` | Detalle de una compra (solo el dueño) |
| `POST` | `/api/v1/purchases/{id}/cancel` | Reembolsa una compra `CONFIRMED` (bloquea si falta <30 min para la función) |
| `POST` | `/api/v1/purchases/tickets/{ticket_code}/validate` | Valida un boleto en sala (rol `admin`/`scanner`); detecta y anula boletos duplicados por doble venta |
| `GET` | `/api/v1/purchases/showtimes/{id}/occupied-seats` | Asientos ocupados de una función, con fallback para datos históricos sin `showtime_id` |
| `GET` | `/api/v1/purchases/internal/movies/{id}/used-ticket` | Interno, protegido por `X-Internal-Token` — usado por `catalog-service` para reseñas |
| `GET` | `/api/v1/purchases/internal/users/{user_id}/purchases` | Interno, protegido por `X-Internal-Token` — usado por `user-service` para `GET /api/v1/users/me/purchases` (ver `../ARCHITECTURE.md`, "Aislamiento de base de datos por servicio", caso 4) |
| `GET` | `/api/v1/purchases/internal/admin/purchases` | Interno, protegido por `X-Internal-Token` — usado por `admin-service` para `/admin/purchases*` (caso 3) |
| `GET` | `/api/v1/purchases/internal/admin/reports/sales` | Interno, protegido por `X-Internal-Token` — usado por `admin-service` para `/admin/reports/sales` (caso 3) |
| `GET` | `/api/v1/purchases/internal/admin/reports/by-movie` | Interno, protegido por `X-Internal-Token` — usado por `admin-service` para `/admin/reports/by-movie` (caso 3) |
| `GET` | `/api/v1/purchases/internal/admin/reports/by-date` | Interno, protegido por `X-Internal-Token` — usado por `admin-service` para `/admin/reports/by-date` (caso 3) |
| `GET` | `/health` | Estado del servicio + si el consumer de Kafka y el reconciler siguen vivos |

## Eventos Kafka

Detalle de payload y semántica de cada uno en
`../kafka-schemas-cinema/event_contracts_operativos.md`.

**Publica:**
- `order.created` — arranca la saga, al crear la compra
- `payment.initiated` — pide a payment-service el cobro en Wompi tras `inventory.reserved` (`flow=wompi`, monto y `expires_at`; sin datos de pago)
- `purchase.confirmed` — solo si la compra se confirmó sin conflictos; dispara el email de confirmación
- `inventory.release` — compensación cuando el pago falla
- `order.refunded` — al cancelar una compra confirmada
- `ticket.validated` — al escanear un boleto en sala

**Consume:**
`inventory.reserved`, `inventory.insufficient`, `payment.success`,
`payment.failed`, `movie.created`, `movie.updated`, `movie.deactivated`,
`user.registered`, `user.deactivated` — estos dos últimos mantienen
sincronizada la copia local de `users`.

## Resiliencia de la saga

El contexto de cada compra en curso (montos, snapshot de la película,
vencimiento del cobro) vive en **Redis con TTL**, no solo en Postgres — es lo que le
permite a `trigger_payment_for_order` reintentar sin perder datos. Un
**guard de vuelo** evita reiniciar un pago si el intento anterior es
reciente. Todos los handlers son idempotentes por `order_id` (`ON CONFLICT`,
chequeos de estado antes de actuar), por lo que el consumer arranca con
`auto_offset_reset="earliest"` y puede reprocesar sin duplicar efectos.

Un **reconciler** (`reconcile_pending_purchases`, tarea de fondo en
`app/main.py`, cada `PAYMENT_RETRY_INTERVAL_SECONDS`) barre las compras
`PENDING` y decide qué hacer si un evento se perdió: reintenta el pago,
verifica si `inventory-service` ya reservó stock sin que el evento llegara,
o cancela liberando lo que corresponda tras `PAYMENT_FLOW_STALE_SECONDS` /
`INVENTORY_DECISION_TIMEOUT_SECONDS`.

### Precios: los calcula el backend

El frontend nunca envía montos: solo asientos y productos
(`concessions: [{code, quantity}]`). booking arma el total en
`app/services/pricing.py` y ese es el monto que se cobra en Wompi.

| Concepto | Precio |
|---|---|
| Boleta General | `movie.price` (lo gestiona el admin por película) |
| Boleta Preferencial | `movie.price` + `PREFERENTIAL_SURCHARGE`; es preferencial la silla cuya fila está en `PREFERENTIAL_ROWS` |
| Comida | Tabla `concession_items` (sembrada por la migración `b7c1d2e3f4a5` con el menú de confitería, sushi, Cinepolitana y Juan Valdez) |
| Valor por servicio | `CONCESSION_SERVICE_FEE`, una vez, si la compra incluye comida |

Cada compra guarda su desglose en `purchase_lines` con los precios del
momento (si luego cambia un precio, la compra no cambia); `total_amount` es
su suma.

| Método | Ruta | Uso |
|---|---|---|
| `GET` | `/api/v1/purchases/pricing?movie_id=` | Precios de boletas, filas preferenciales, menú y valor por servicio (público) |
| `POST` | `/api/v1/purchases/quote` | Desglose y total exactos de una compra antes de crearla (mismo cuerpo que `POST /purchases`; no reserva nada) |

`GET /api/v1/purchases/{id}` devuelve también `lines`.

**Sillas reembolsadas:** el índice único `ix_ticket_showtime_seat` ignora los
tickets `CANCELLED` (migración `c8d2e3f4a5b6`), así que una silla reembolsada
vuelve a venderse. Si aun así el insert choca, la compra se cancela y se
devuelve el pago; lo mismo si el reconciliador la cancela por vencimiento.

### Pago con Wompi

La compra ya no recibe datos de tarjeta ni PSE: la persona paga en el Web
Checkout de Wompi (ver `payment-service-cinema/README.md`).

- Al iniciar el cobro, booking fija `payment_expires_at` = ahora +
  `PAYMENT_CHECKOUT_TTL_SECONDS` (10 min por defecto): es el vencimiento del
  enlace de Wompi. Los asientos quedan retenidos en Redis ese tiempo (más el de
  la decisión de inventario), y el contexto de la compra hasta la última
  decisión del reconciliador.
- Mientras la compra está en `awaiting_payment_result`, el reconciliador **no
  cancela**: la persona está pagando. Re-publica `payment.initiated` hasta
  `PAYMENT_MAX_INIT_ATTEMPTS` veces (inofensivo: payment-service reutiliza el
  cobro por `order_id`) y cancela solo cuando pasa `payment_expires_at` +
  `PAYMENT_RESULT_GRACE_SECONDS` sin resultado.
- Si llega `payment.success` para una compra ya cancelada (pago tardío) o el
  asiento se vendió dos veces, booking pide el reembolso a payment-service.
- `payment_summary` de `GET /api/v1/purchases/{id}` expone `status`,
  `payment_expires_at`, `payment_reference` (`cinemaplus-…`),
  `payment_method_type` y, tras cancelar, `refund_status`/`refund_detail`.

Los reembolsos (`POST /internal/refunds` de payment-service, con
`X-Internal-Token`) pasan por un **circuit
breaker respaldado en Redis** (`app/core/circuit_breaker.py`): tras 3 fallos
consecutivos abre por 60s y responde `503` sin intentar la llamada.

## Migraciones (Alembic)

```bash
alembic current          # revisión actual de la BD
alembic upgrade head     # aplicar migraciones pendientes
```

`app/main.py` ya hace esto automáticamente al arrancar (estampa la
revisión base si la BD nunca pasó por Alembic, luego `upgrade head`). Guía
completa de restauración/migración de la BD:
`../db_asuntos/docDBcambios.md` (Parte 6 para el detalle de comandos).

## Variables de entorno clave

| Variable | Para qué sirve |
|---|---|
| `DATABASE_URL` | Postgres de `cinema_booking` — misma instancia Railway `mainline` que auth/catalog/user (discrepancia corregida 2026-09-18, ver `../IMPLEMENTATION-GUIDE.md` Fase 0) |
| `JWT_JWKS_URL` / `JWT_ISSUER` | Dónde auth-service publica la clave pública con que se validan los tokens (RS256) y el emisor que se exige |
| `KAFKA_ENABLED`, `KAFKA_BOOTSTRAP_SERVERS`, `KAFKA_API_KEY`, `KAFKA_API_SECRET` | Confluent Cloud — si `KAFKA_ENABLED=false` las compras se crean pero la saga nunca corre (queda advertido en el log de arranque) |
| `PAYMENT_SERVICE_URL` | Para reembolsos (HTTP, no Kafka) |
| `CATALOG_SERVICE_URL` | Para validar showtimes al crear una compra |
| `PAYMENT_RETRY_INTERVAL_SECONDS`, `PAYMENT_MAX_INIT_ATTEMPTS`, `PAYMENT_FLOW_STALE_SECONDS`, `INVENTORY_DECISION_TIMEOUT_SECONDS` | Tuning del reconciler |
| `REDIS_URL` | Contexto de pago en curso, circuit breaker, y blacklist de JWT compartida con `auth-service` |
| `INTERNAL_SERVICE_TOKEN` | Header `X-Internal-Token` que exigen las rutas `/internal/*` (usadas por `catalog-service`, `user-service` y `admin-service`) — debe coincidir con el mismo valor allá |

## Dependencias

- **HTTP** → `payment-service` (solo reembolsos; la iniciación del pago va por Kafka), `catalog-service` (validar showtime al crear la compra)
- **Kafka** → `inventory-service` (reserva/libera stock), `payment-service` (inicia/resuelve el cobro), `catalog-service` y `notification-service` (reaccionan a `purchase.confirmed`/`order.refunded`), `admin-service`/`auth-service` (sincronizan `movies`/`users` locales)

> **Si `POST /api/v1/purchases` empieza a fallar la validación de showtime
> para funciones que deberían existir**, no es un problema de este servicio
> ni de sus migraciones: `cinema_booking` puede estar perfectamente al día
> en Alembic y el fallo seguir ocurriendo porque `movie_showtimes` (en
> `cinema_catalog`, de donde lee `catalog-service`) tiene datos sembrados
> con fechas fijas que ya vencieron. En producción esto se refresca solo en
> cada renovación mensual de Railway (`db_asuntos/scripts/02_restore_target.sh`
> / `03_seed_only.sh` ya invocan `generate_showtimes.py` al final); si el
> problema aparece entre renovaciones, ver
> `../db_asuntos/docDBcambios.md` (Parte 7) y
> `../db_asuntos/db_cinema_seeds/generate_showtimes_readme.md`.

## Correr en local

```bash
# Standalone (requiere Postgres y Redis accesibles, ver .env)
uvicorn app.main:app --reload --port 8004

# Como parte del stack completo (recomendado)
cd ../infra-cinema
docker compose -f docker-compose.yml -f docker-compose.dev.yml up --build booking-service
```

## Eventos que no se pierden (outbox)

Cada evento se guarda en la misma transacción que el cambio que anuncia (tabla `booking_outbox`). Un proceso aparte
lo publica en Kafka y reintenta hasta lograrlo. Puede llegar repetido, pero no perderse. La migración se aplica sola
al arrancar. Las pruebas de este flujo están en [`contract/`](contract/README.md).

## Flujo de trabajo: Gitflow

| Rama        | Sale de   | Entra a (vía PR)         | Método en GitHub | Para |
| ----------- | --------- | ------------------------ | ---------------- | ---- |
| `main`      | —         | —                        | —                | Lo que está en producción. Cada merge es una versión. |
| `develop`   | `main`    | —                        | —                | Integración de lo próximo a publicar. Rama por defecto. |
| `feature/*` | `develop` | `develop`                | **Squash**       | Una funcionalidad o cambio: `feature/mi-cambio`. |
| `release/*` | `develop` | `main` y luego `develop` | **Merge** a `main`; **Squash** a `develop` | Preparar una versión: `release/1.0.0`. Solo ajustes finales. |
| `hotfix/*`  | `main`    | `main` y luego `develop` | **Merge** a `main`; **Squash** a `develop` | Corrección urgente en producción. |

- **Nadie hace push directo** a `main` ni a `develop`: todo entra por pull request, con los checks de CI en verde.
- **En `develop` se usa squash:** cada feature queda como un solo commit con el título del PR.
- **En `main` se usa merge commit:** cada release o hotfix queda visible como una unidad.
- **Todavía no hay releases:** la app no está completa, así que `main` se queda como está hasta el
  primer `release/*`. Desde entonces, cada versión se etiqueta en `main` (`git tag -a v1.0.0`) con
  [versionado semántico](https://semver.org/lang/es/).

```bash
git switch develop && git pull
git switch -c feature/mi-cambio
# ...commits...
git push -u origin feature/mi-cambio   # abrir PR hacia develop → Squash and merge
```

## CI/CD

GitHub Actions (`.github/workflows/`) corre en cada PR hacia `main` o `develop`. Los rulesets exigen
estos checks; si se renombra un job, hay que actualizar `.github/rulesets/*.json`.

| Check | Qué revisa |
| ----- | ---------- |
| `Lint` | Ruff con las reglas de `ruff.toml`. |
| `Calidad y build` | Instala las dependencias, compila todo el código y carga la app con configuración falsa (sin base de datos ni Kafka); corre las pruebas con pytest. |
| `Imagen Docker` | Construye la imagen y comprueba que la app carga dentro de ella, sin red. |

Con cada push a `develop` o `main` (es decir, al fusionar un PR), y solo si pasaron los checks, se
publica en Docker Hub **la misma imagen que se probó** (no se reconstruye):

- `develop` → `<usuario>/booking-service-cinema:develop` y `:<sha>`
- `main` → `<usuario>/booking-service-cinema:latest` y `:<sha>`

El flujo no despliega en ningún servicio (tampoco en Render): solo publica la imagen.

### Configuración en GitHub (una vez)

- **Rulesets:** `main` y `develop` se protegen importando `.github/rulesets/main.json` y
  `.github/rulesets/develop.json` en *Settings → Rules → Rulesets → Import a ruleset*. Exigen PR, los
  checks de la tabla de arriba, y no permiten borrar la rama ni forzar pushes. `main` solo acepta
  merge commit y `develop` solo squash.
- **Settings → General:** rama por defecto `develop`; permitir merge commits y squash (no rebase);
  activar *Automatically delete head branches*.
- **Secrets** (*Settings → Secrets and variables → Actions*): `DOCKER_USERNAME` y `DOCKER_TOKEN`
  (token de acceso de Docker Hub con permiso de escritura).
