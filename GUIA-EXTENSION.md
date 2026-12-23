# Guía: agregar un endpoint para levantar una orden

Al terminar tendrás `POST /ordenes/{oficio}/levantamiento`, que deja una orden VIGENTE en estado LEVANTADA: ya no retiene
más dinero.

| Situación | Respuesta |
|---|---|
| Orden vigente | 200 con la orden en LEVANTADA |
| Ya estaba levantada (solicitud repetida) | 200, sin cambios |
| Orden CUMPLIDA | 409 `ORDEN_NO_VIGENTE` |
| No existe | 404 `ORDEN_NO_EXISTE` |
| `X-Consumidor` distinto de EMBARGOS | 403 |

Lo ya retenido **no se devuelve** y sus depósitos pendientes se consignan igual. Devolver dinero sería otra función.

## Antes de empezar

Con Docker abierto, ejecuta `./mvnw test`: todo debe pasar. Así está organizado el código, en
`src/main/java/co/banconevado/embargos`:

| Carpeta | Qué contiene |
|---|---|
| `web` | Endpoints, permisos y códigos HTTP |
| `aplicacion` | Pasos de cada operación y su transacción |
| `dominio` | Reglas del reglamento, sin base de datos |
| `persistencia` | SQL |
| `cdj` | Envío de depósitos |

Tres reglas que no debes romper:

1. **Bloquea primero las cuentas del cliente** y después lee la orden. Un abono puede estar reteniendo para ella en ese
   mismo momento.
2. **No llames a la CDJ dentro de una transacción.** Eso causó el incidente del 15 de diciembre.
3. **No escribas el documento ni la cuenta completos en los registros.** Usa `Enmascarar.dato(...)`.

## Paso 1. Escribe la prueba

Crea `src/test/java/co/banconevado/embargos/LevantamientoTest.java`:

```java
package co.banconevado.embargos;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

class LevantamientoTest extends BaseIntegracion {

    @Test
    void unaOrdenLevantadaNoRetieneMas() {
        crearCuenta("L-0001", "CC 90000001", "CORRIENTE", 100);
        orden("LEV-1", "CC 90000001", "EJECUTIVA", 1_000).expectStatus().isCreated();

        for (int vez = 0; vez < 2; vez++) { // la segunda es una solicitud repetida
            levantar("LEV-1", "EMBARGOS").expectStatus().isOk().expectBody()
                    .jsonPath("$.estado").isEqualTo("LEVANTADA")
                    .jsonPath("$.valorRetenido").isEqualTo(100);
        }
        abono("LEV-AB-1", "L-0001", 500).expectStatus().isOk().expectBody()
                .jsonPath("$.valorRetenido").isEqualTo(0);
    }

    @Test
    void casosRechazados() {
        crearCuenta("L-0002", "CC 90000002", "CORRIENTE", 100);
        orden("LEV-2", "CC 90000002", "EJECUTIVA", 100).expectStatus().isCreated();

        levantar("LEV-2", "EMBARGOS").expectStatus().isEqualTo(409).expectBody()
                .jsonPath("$.codigo").isEqualTo("ORDEN_NO_VIGENTE");
        levantar("NO-EXISTE", "EMBARGOS").expectStatus().isNotFound();
        levantar("LEV-2", "NUCLEO").expectStatus().isForbidden();
    }

    private WebTestClient.ResponseSpec levantar(String oficio, String consumidor) {
        return publicar(consumidor, "/ordenes/" + oficio + "/levantamiento", "{}");
    }
}
```

Ejecuta `./mvnw test -Dtest=LevantamientoTest`. Debe **fallar**, porque el endpoint aún no existe.

## Paso 2. Permite el estado en la base de datos

Crea `src/main/resources/db/migration/V3__levantar_orden.sql`. Nunca edites V1 ni V2: ya se aplicaron.

```sql
ALTER TABLE orden DROP CONSTRAINT orden_estado_valido;
ALTER TABLE orden ADD CONSTRAINT orden_estado_valido CHECK (estado IN ('VIGENTE', 'CUMPLIDA', 'LEVANTADA'));
```

## Paso 3. Agrega el estado y el código de error

- En `dominio/EstadoOrdenEnum.java`, agrega `LEVANTADA` después de `CUMPLIDA`.
- En `aplicacion/NegocioException.java`, agrega `ORDEN_NO_VIGENTE` al final de `CodigoEnum`.
- En `web/ManejadorErrores.java`, agrega `ORDEN_NO_VIGENTE` a la línea de `HttpStatus.CONFLICT`. Si lo olvidas, no compila.

## Paso 4. Escribe el SQL

En `persistencia/OrdenRepositorio.java`, antes de la última llave:

```java
    public Mono<Void> levantar(String oficio) {
        return db.sql("UPDATE orden SET estado = 'LEVANTADA' WHERE oficio = :oficio AND estado = 'VIGENTE'")
                .bind("oficio", oficio).then();
    }
```

No hay que tocar los abonos: solo buscan órdenes con estado VIGENTE.

## Paso 5. Escribe la operación

En `aplicacion/OrdenServicio.java`, antes de la última llave. Agrega también el import de
`co.banconevado.embargos.dominio.EstadoOrdenEnum`.

```java
    public Mono<OrdenDetalladaRecord> levantar(String oficio) {
        return consultar(oficio)
                .flatMap(detalle -> cuentas.bloquearPorDocumento(detalle.orden().documento()))
                // Se lee otra vez: un abono pudo cumplir la orden mientras se esperaba el bloqueo.
                .then(Mono.defer(() -> consultar(oficio)))
                .flatMap(detalle -> switch (detalle.orden().estado()) {
                    case LEVANTADA -> Mono.just(detalle);
                    case CUMPLIDA -> Mono.<OrdenDetalladaRecord>error(
                            new NegocioException(CodigoEnum.ORDEN_NO_VIGENTE, "La orden ya está cumplida"));
                    case VIGENTE -> ordenes.levantar(oficio).then(Mono.defer(() -> consultar(oficio)));
                })
                .as(transaccion::transactional);
    }
```

## Paso 6. Expón el endpoint

En `web/OrdenControlador.java`, antes de la última llave:

```java
    @PostMapping("/{oficio}/levantamiento")
    Mono<OrdenRespuestaRecord> levantar(@PathVariable("oficio") String oficio) {
        return servicio.levantar(oficio).map(OrdenRespuestaRecord::de);
    }
```

El permiso ya está cubierto: `ConsumidorFilter` exige EMBARGOS en todo lo que empieza por `/ordenes/`.

## Paso 7. Comprueba y entrega

1. `./mvnw test`: deben pasar tu prueba y todas las anteriores.
2. Agrega el endpoint al README y registra la decisión en `DECISIONES.md`.

| Si ves esto | Revisa |
|---|---|
| `violates check constraint "orden_estado_valido"` | La migración V3 del paso 2 |
| `the switch expression does not cover all possible input values` | El paso 3, en `ManejadorErrores` |
| `Could not find a valid Docker environment` | Que Docker esté abierto |
| 404 al levantar una orden que sí existe | La ruta del paso 6 |
