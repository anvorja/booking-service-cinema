# booking-service-cinema

Dirige la compra de boletas: crea la orden, coordina el cupo y el pago por eventos, confirma o cancela, y gestiona los
reembolsos y la validación de boletas en la entrada.

Dueño de `cinema_booking`. Guarda copias de `users` y `movies`, sincronizadas por Kafka, para validar una compra sin
preguntar a otros servicios.

## Stack

Java 21 y Spring Boot 4.2, con arquitectura limpia (scaffold de Bancolombia), puerto **8004**.

**Hay otra versión en Python en la rama `python`**, con las mismas rutas, eventos, base y variables. La que opera es esta.

Por qué Spring MVC con hilos virtuales y no WebFlux: [COMPARACION.md](COMPARACION.md).

| Módulo | Qué contiene |
|---|---|
| `domain/model` | Reglas de las compras y los puertos (`gateways`). Java puro |
| `domain/usecase` | Un caso de uso por intención: comprar, pedir el cobro, confirmar, reembolsar… |
| `infrastructure/driven-adapters` | Base de datos, Redis, eventos (outbox y Kafka), `catalog` y `payment` |
| `infrastructure/entry-points` | API, consumidor de Kafka y reconciliación periódica |
| `applications/app-service` | Arranque y configuración |

## API

| Método | Ruta | Qué hace |
|---|---|---|
| `POST` | `/api/v1/purchases` | Crea la compra en `PENDING` y publica `order.created` (arranca la saga). Con `Idempotency-Key`, repetirla devuelve la misma compra |
| `GET` | `/api/v1/purchases` | Historial de compras del usuario autenticado |
| `GET` | `/api/v1/purchases/{id}` | Detalle de una compra (solo el dueño) |
| `POST` | `/api/v1/purchases/{id}/cancel` | Reembolsa una compra `CONFIRMED` (no si falta menos de 30 min o ya se usó una boleta) |
| `POST` | `/api/v1/purchases/tickets/{ticket_code}/validate` | Valida un boleto en sala (rol `admin`/`scanner`); detecta y anula boletos duplicados por doble venta |
| `GET` | `/api/v1/purchases/showtimes/{id}/occupied-seats` | Asientos ocupados de una función, con fallback para datos históricos sin `showtime_id` |
| `GET` | `/api/v1/purchases/internal/movies/{id}/used-ticket` | Interno, protegido por `X-Internal-Token` — usado por `catalog-service` para reseñas |
| `GET` | `/api/v1/purchases/internal/users/{user_id}/purchases` | Interno, protegido por `X-Internal-Token` — usado por `user-service` para `GET /api/v1/users/me/purchases` (ver `../ARCHITECTURE.md`, "Aislamiento de base de datos por servicio", caso 4) |
| `GET` | `/api/v1/purchases/internal/admin/purchases` | Interno, protegido por `X-Internal-Token` — usado por `admin-service` para `/admin/purchases*` (caso 3) |
| `GET` | `/api/v1/purchases/internal/admin/reports/sales` | Interno, protegido por `X-Internal-Token` — usado por `admin-service` para `/admin/reports/sales` (caso 3) |
| `GET` | `/api/v1/purchases/internal/admin/reports/by-movie` | Interno, protegido por `X-Internal-Token` — usado por `admin-service` para `/admin/reports/by-movie` (caso 3) |
| `GET` | `/api/v1/purchases/internal/admin/reports/by-date` | Interno, protegido por `X-Internal-Token` — usado por `admin-service` para `/admin/reports/by-date` (caso 3) |
| `GET` | `/health` | Estado del servicio |

### Precios

La web envía sillas y productos, nunca montos. El total que se cobra en Wompi lo calcula `PricePolicy`:

| Concepto | Precio |
|---|---|
| Boleta General | El de la película (lo gestiona admin) |
| Boleta Preferencial | General + `PREFERENTIAL_SURCHARGE`, en las filas `PREFERENTIAL_ROWS` |
| Comida | Tabla `concession_items` |
| Valor por servicio | `CONCESSION_SERVICE_FEE`, una vez, si hay comida |

`GET /pricing?movie_id=` y `POST /quote` son públicas: precios del menú y total exacto antes de comprar. Cada compra guarda
su desglose en `purchase_lines`.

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
`user.registered`, `user.deactivated`, `user.reactivated` — los tres últimos mantienen
sincronizada la copia local de `users`.

Cada evento se guarda en la misma transacción que el cambio que anuncia (`booking_outbox`) y se publica después, con
reintentos. Puede llegar repetido, pero no perderse. Un mensaje que no se puede procesar va a `<tema>.dlq`.

**Cada evento se valida antes de procesarlo** contra el schema de su topic (`EventContracts`). Si no lo cumple, va a
`<topic>.dlq` con el campo que falló, sin el valor recibido. Se ignoran los campos que el schema no conoce y no se
revisa el formato de los textos, igual que en los servicios en Python. Las copias de `infrastructure/entry-points/event-consumer/src/main/resources/schemas` vienen de
`kafka-schemas-cinema`: se actualizan allá con `python copias.py`, no a mano aquí.

Los eventos que publica llevan el id de la compra como clave (`order_id`, `order_context.order_id` en
`payment.initiated` o `purchase_id` en `ticket.validated`): los de una misma compra caen en la misma partición y
llegan en orden. Lo prueba B17 en `contract/`.

## Cómo avanza una compra

1. `POST /purchases`: se retienen las sillas en Redis y se pide el cupo (`order.created`).
2. `inventory.reserved`: se pide el cobro (`payment.initiated`), con 10 minutos para pagar.
3. `payment.success`: se emiten las boletas y se avisa (`purchase.confirmed`).

Los pasos y a cuáles se puede pasar están en un solo lugar, `PurchaseStage` (dominio). Los casos de uso preguntan
`canMoveTo` y avanzan con `Purchase.moveTo`, que rechaza un salto no permitido:

```mermaid
stateDiagram-v2
    [*] --> AWAITING_INVENTORY: POST /purchases
    AWAITING_INVENTORY --> AWAITING_PAYMENT: inventory.reserved
    AWAITING_INVENTORY --> CONFIRMED: payment.success (no debería pasar; ya se cobró)
    AWAITING_INVENTORY --> CANCELLED: sin cupo o sin respuesta
    AWAITING_PAYMENT --> AWAITING_PAYMENT: otro intento de cobro
    AWAITING_PAYMENT --> CONFIRMED: payment.success
    AWAITING_PAYMENT --> CANCELLED: payment.failed o enlace vencido
    CONFIRMED --> REFUNDED: reembolso
    CANCELLED --> [*]
    REFUNDED --> [*]
```

Se guarda como antes (`status` y `payment_info.status`), así que la versión en Python lee y escribe lo mismo. Los
reintentos del cobro llevan su propio estado en Redis (`Checkout.State`), dentro de `AWAITING_INVENTORY` y
`AWAITING_PAYMENT`.

Si algo no llega, el **reconciliador** lo retoma cada `PAYMENT_RETRY_INTERVAL_SECONDS`, o cancela y libera el cupo. Si alguien
paga una compra ya cancelada, o la silla se vendió dos veces, se le devuelve el dinero. Con `payment` caído, los reembolsos
dejan de insistir un minuto tras 3 fallos.

Las consultas a `catalog` y `payment` van fuera de las transacciones: no ocupan conexiones de la base mientras responden.

## Base de datos

Crea lo que falte al arrancar (`schema-booking.sql`). En una base que ya usó la versión en Python no cambia nada.
`MIGRATE_ON_START=false` lo desactiva.

## Variables de entorno

Todas en `.env.example`. Las esenciales: `DATABASE_URL`, `REDIS_URL`, `JWT_JWKS_URL` (la clave pública de auth-service, que firma los tokens con RS256),
`INTERNAL_SERVICE_TOKEN` (el mismo en todos los servicios), `KAFKA_*`, `CATALOG_SERVICE_URL` y `PAYMENT_SERVICE_URL`.
`CORS_ORIGINS`: los orígenes del frontend que llaman directo desde el navegador, separados por coma (vacío: ninguno;
tras Traefik la web está en el mismo origen).

Hacia PostgreSQL hay límites por defecto (5 s para conectar, 15 s por consulta, 10 s para obtener una conexión del
pool); los que traiga `DATABASE_URL` ganan.

Con `KAFKA_ENABLED=false` las compras se crean, pero no avanzan.

## Trazas

Cada petición recibe un `trace_id` (OpenTelemetry, con `spring-boot-starter-opentelemetry`) que sigue por HTTP y por
Kafka en el encabezado W3C `traceparent`. Sale en cada línea de log y vuelve al cliente en `X-Request-Id`. Las
llamadas a catalog y payment también la llevan. Los eventos de la outbox guardan la traza de quien los generó
(`trace_context`) y salen con ella; cada mensaje que consume se procesa dentro de la traza de quien lo publicó. Con
`MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT` (lo pone `infra-cinema/docker-compose.monitoring.yml`) las
trazas se envían a Jaeger; sin ella, el id igual viaja. Código en el módulo `trace-context`.

## Llamadas a otros servicios

Las llamadas a catalog y payment reintentan hasta 3 veces, esperando al azar entre 0 y una cota que se duplica
(`Backoff`). A catalog, ante un fallo de red o un 502, 503 o 504. El reembolso a payment, solo si la conexión no llegó
a abrirse: si payment lo recibió, pudo estar anulando el cobro en Wompi. Con payment caído, el circuit breaker deja de
insistir 60 s.

Toda la operación tiene un plazo de 12 s (`Backoff.BUDGET`): la espera del turno para catalog, cada intento y las
pausas salen de él, y un intento nunca espera más de lo que queda. Quien compra no se queda esperando minutos.

Si auth no entrega sus claves públicas (caído al arrancar), la petición recibe 503, no 500. Los 401 y 403 llevan el
mismo cuerpo de error que el resto (`code` y `detail`).

Los errores siguen el mismo modelo que payment: cada caso es una subclase de `DomainException` con su `CODE` en
`domain/model/.../exceptions`, y solo `ErrorHandler` decide el código HTTP. Los códigos son contrato y no cambian:

| `code` | HTTP | Cuándo |
|---|---|---|
| `MALFORMED` | 422 | Datos mal formados |
| `REJECTED` | 400 | Las reglas no lo permiten (función empezada, silla inexistente…) |
| `UNAUTHORIZED` / `FORBIDDEN` | 401 / 403 | Sin sesión / sin permiso |
| `NOT_FOUND` | 404 | No existe o no es de quien lo pide |
| `CONFLICT` | 409 | Otra operación llegó primero (silla vendida, operación en curso) |
| `REFUND_FAILED` | 502 | payment respondió y no hizo el reembolso |
| `UNAVAILABLE` | 503 | Otro servicio no responde |

## Correr en local

```bash
./gradlew build                        # compilar y probar (necesita Docker: Testcontainers)
cd ../infra-cinema                     # con el resto de los servicios
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build booking-service
```

Los adaptadores de PostgreSQL y Redis se prueban contra contenedores reales (Testcontainers): que una silla no se
venda dos veces, que el bloqueo de fila haga esperar al segundo, que dos réplicas creen el esquema a la vez, y la
retención de sillas y los bloqueos en Redis. Las pruebas de la saga completa están en [`contract/`](contract/README.md).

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
| `Lint` | Ruff en las pruebas de contrato. |
| `Calidad y build` | Compila, corre las pruebas, exige 90 % de cobertura en el dominio y que se respete la arquitectura. |
| `Imagen Docker` | Construye la imagen y comprueba que arranca sin red. |
| `Contrato (Kafka y HTTP)` | La saga completa desde fuera, y el cambio entre las versiones en Python y Java. |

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
