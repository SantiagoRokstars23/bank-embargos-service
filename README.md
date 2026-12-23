# Servicio de embargos — Banco Nevado

Retiene lo que ordena el juzgado según el reglamento del banco. Java 21, Spring Boot WebFlux, R2DBC y PostgreSQL.

## Requisitos

Java 21 o superior y Docker en ejecución. Maven no hace falta: se usa el wrapper (`mvnw.cmd` en Windows).

## Ejecutar

```bash
docker compose up -d --wait     # PostgreSQL en 127.0.0.1:5433
./mvnw spring-boot:run          # http://localhost:8080
```

```bash
curl -X POST localhost:8080/ordenes -H 'X-Consumidor: EMBARGOS' -H 'Content-Type: application/json' \
  -d '{"oficio":"OF-1001","documento":"CC 1019283746","tipo":"EJECUTIVA","valor":15000000}'
```

## Probar

```bash
./mvnw test
```

Las pruebas crean su propio PostgreSQL con Testcontainers; no usan el de `docker compose`.
