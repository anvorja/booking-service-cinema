# El camino de compra en WebFlux

Sirve para comparar, **no opera**. Hace los mismos pasos que `POST /api/v1/purchases` y reutiliza las reglas de `domain/model`.
Los resultados están en `COMPARACION.md`, en `develop`.

```bash
./gradlew bootJar
docker build -t booking-service-cinema:webflux -f Dockerfile build/libs
docker build -t booking-service-cinema:contract https://github.com/anvorja/booking-service-cinema.git#develop   # Spring MVC
docker build -t booking-service-cinema:python https://github.com/anvorja/booking-service-cinema.git#python
carga/comparar.sh                                             # unos 20 minutos
```
