# Comparación de cuatro versiones de booking

Se midió lo que más pesa, **comprar una boleta**, el 4 de diciembre de 2026.

**Conviene la que ya opera: Spring MVC con hilos virtuales.** Rinde lo mismo que WebFlux y el código es más simple. Cuando
`catalog` está lento y hay mucha gente, duplica a los hilos normales.

## Resultados

Compras por segundo, con una copia de 2 CPU y 768 MB:

| | Spring MVC, hilos virtuales | Spring MVC, hilos normales | WebFlux | Python |
|---|---|---|---|---|
| `catalog` responde en 50 ms, 50 personas | 389 | 399 | 391 | 60 |
| `catalog` responde en 50 ms, 500 personas | 739 | 835 | 733 | 59 |
| `catalog` responde en 500 ms, 50 personas | 49 | 49 | 49 | 10 |
| `catalog` responde en 500 ms, 500 personas | **415** | 191 | **408** | 9 |

El 95 % de las compras tardó menos de:

| | Spring MVC, hilos virtuales | Spring MVC, hilos normales | WebFlux | Python |
|---|---|---|---|---|
| 50 ms, 50 personas | 0,2 s | 0,2 s | 0,2 s | 0,9 s |
| 50 ms, 500 personas | 1,2 s | 1,0 s | 1,1 s | 8,6 s |
| 500 ms, 50 personas | 1,1 s | 1,0 s | 1,1 s | 5,3 s |
| 500 ms, 500 personas | **1,5 s** | 3,1 s | **1,4 s** | 52 s |

Ninguna versión dio errores. Memoria máxima: 540 MB, 456 MB, 360 MB y 167 MB.

## Qué dice

- **Hilos virtuales contra hilos normales:** con un `catalog` rápido, los normales rinden igual o un poco más. Con uno lento, se
  quedan sin hilos (Tomcat usa 200) y rinden la mitad.
- **Hilos virtuales contra WebFlux:** iguales, con una diferencia menor del 5 %. WebFlux usa un tercio menos de memoria, pero
  obliga a reescribir los casos de uso y las consultas, y los errores son más difíciles de seguir.
- **Python** rinde menos sobre todo porque limita a 10 compras a la vez por copia. Se puso así para no agotar sus conexiones
  a la base, y en esta prueba no se cambió.

## Cómo se midió

- **Igual para todas:** 2 CPU, 768 MB, 10 conexiones a PostgreSQL en las dos de Java, 30 segundos por caso, tras 20 de
  calentamiento. Cada persona compra una silla distinta, sin parar (`k6`).
- **Sin Kafka:** solo se mide aceptar la compra, no la saga completa. Con `catalog` simulado, que tarda lo indicado en cada
  consulta; cada compra hace dos.
- **Sin el límite** de 10 consultas a `catalog` que lleva la versión que opera (`CATALOG_AT_ONCE`): se medía la versión, no el
  límite. Con él, una copia rinde menos cuando `catalog` está lento.
- **Las dos de Spring MVC hacen un poco más de trabajo:** comprueban la clave contra compras repetidas, que WebFlux no implementa.
- **Una sola medición por caso, en un computador de 12 núcleos:** las diferencias pequeñas no significan nada.

## Dónde está cada versión

| Versión | Rama |
|---|---|
| Spring MVC, la que opera | `develop` |
| WebFlux, solo el camino de compra | `webflux` |
| Python | `python` |

Para repetirla: `webflux/README.md`, en la rama `webflux`.
