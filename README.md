# Servicio de embargos — Banco Nevado

Retiene lo que ordena el juzgado según el reglamento del banco. Java 21, Spring Boot WebFlux, R2DBC y PostgreSQL.

## Requisitos

Java 21 o superior y Docker en ejecución. Maven no hace falta: se usa el wrapper (`mvnw.cmd` en Windows).

## Ejecutar

```bash
docker compose up -d --wait     # PostgreSQL en 127.0.0.1:5433
export CDJ_API_KEY=clave-local  # PowerShell: $env:CDJ_API_KEY = "clave-local"
./mvnw spring-boot:run          # http://localhost:8080
```

Sin `CDJ_API_KEY` el servicio no arranca. Para simular la CDJ en el puerto 8089, con la latencia del enunciado:
`docker compose --profile carga up -d cdj`. Las demás variables están en `.env.example` y `application.yml`.

```bash
curl -X POST localhost:8080/ordenes -H 'X-Consumidor: EMBARGOS' -H 'Content-Type: application/json' \
  -d '{"oficio":"OF-1001","documento":"CC 1019283746","tipo":"EJECUTIVA","valor":15000000}'
```

## Probar

```bash
./mvnw test
```

Las pruebas crean su propio PostgreSQL con Testcontainers; no usan el de `docker compose`.

| Prueba | Qué cubre |
|---|---|
| `ReglamentoEmbargosTest` | Artículos 6 a 9, sin base de datos |
| `ApiTest` | S01 a S14, validaciones, permisos y concurrencia |
| `ContratoCdjTest` | CDJ simulada: 201, 422, 503, respuesta tardía y conexión cortada; datos personales en los registros |

## Medir el rendimiento

```bash
bash carga/ejecutar.sh          # cerca de 2 min; en Windows, desde Git Bash
```

Tras 30 s de calentamiento, envía 120 abonos/s durante 45 s: 10/s a una sola cuenta embargada y 110/s repartidos en 10.000 cuentas. La CDJ simulada
responde con p50 de 900 ms y p95 de 2,8 s. Falla si el p95 supera 300 ms o si hay algún error. Usa los puertos 8080,
8089 y 5433, y recrea la base `embargos_carga`.

Resultado del 23 de diciembre de 2026, con una réplica y todo en el mismo portátil (12 procesadores):

| Medida | Resultado | Límite |
|---|---|---|
| Ritmo sostenido | 5.402 abonos, 120/s | 120/s |
| p95 total | 47 ms | 300 ms |
| p95 de la cuenta con 10 abonos/s | 55 ms | 300 ms |
| Máximo | 206 ms | — |
| Errores | 0 | 0 |
| Depósitos al terminar | 521 constituidos y 268 en cola (incluye el calentamiento) | 24 h |

Los depósitos en cola son esperables: una réplica consigna unos 7 por segundo y la prueba genera más de 10.

**El resultado depende del calentamiento.** Estas son todas las ejecuciones con la CDJ simulada funcionando:

| Calentamiento | p95 total | p95 de la cuenta caliente | ¿Cumple? |
|---|---|---|---|
| 10 s | 41 ms | 49 ms | Sí |
| 10 s | 279 ms | 669 ms | No |
| 10 s (con diagnóstico) | 587 ms | 976 ms | No |
| 30 s (con diagnóstico) | 51 ms | 59 ms | Sí |
| 30 s | 47 ms | 55 ms | Sí |

En la tercera, los picos se concentraron en los primeros 20 s. PostgreSQL casi no tuvo esperas de bloqueo ni de disco, y
la pausa máxima de GC fue de 29 ms. En la cuarta, la CPU del portátil, compartida con Docker, OneDrive y el antivirus,
pasó del 90 % durante buena parte de la prueba. El arranque en frío queda como riesgo R-11.

## Documentos

- [DECISIONES.md](DECISIONES.md): decisiones, alternativas y supuestos
- [INCIDENTE.md](INCIDENTE.md): análisis del 15 de diciembre
- [RIESGOS.md](RIESGOS.md): riesgos técnicos
- [GUIA-EXTENSION.md](GUIA-EXTENSION.md): cómo agregar el levantamiento de una orden
