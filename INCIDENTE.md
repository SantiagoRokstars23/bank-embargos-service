# Incidente del 15 de diciembre de 2026

**Causa raíz:** la versión 2.4.1 llamaba a la CDJ dentro de la transacción del abono, con la cuenta bloqueada.
Una sola cuenta embargada con muchos abonos dejó sin conexiones a todo el banco (31.046 abonos sin confirmar).
Además, cada intento usaba una referencia nueva, y al deshacer la transacción el depósito quedaba en la CDJ sin
retención en el banco (318 depósitos).

## Cronología (hora de Colombia, UTC-5)

| Hora | Hecho |
|---|---|
| 8:55 a. m. | Inician dos réplicas, cada una con un máximo de 20 conexiones. |
| 9:00:00 | Operación normal: 112 abonos/s, p95 de 38 ms. Solo el 0,4 % de los abonos tiene retención. |
| 9:01:12 | AB-88120 (cuenta 1101-0900): 933 ms en total, 911 de ellos esperando a la CDJ con la cuenta bloqueada. |
| 9:03:00 | La cuenta 1101-0900 recibe 156 abonos/min; lo normal son 14 por hora. |
| 9:04:03 – 9:04:08 | AB-90417 espera el bloqueo 4.420 ms y envía b20d-77 a la CDJ. El Núcleo corta a los 5 s: ROLLBACK. |
| 9:04:13 | El reintento de AB-90417 crea **otro** depósito, e94a-12, y hace COMMIT. |
| 9:06:00 | p95 de 4.980 ms con 109 abonos/s. |
| 9:06:30 | Las dos réplicas tienen 20 de 20 conexiones en uso; 214 y 231 solicitudes en espera. |
| 9:07:15 | AB-91855, de una cuenta **sin órdenes**, espera 4.610 ms una conexión para 6 ms de consultas. |
| 9:10:00 | PostgreSQL: de 40 conexiones, 37 esperan un bloqueo. CPU al 7 %. |
| 9:18:22 | AB-91855 agota sus tres reintentos. |
| 9:25:00 | 11.870 abonos sin confirmar; 11.702 (98,6 %) son de cuentas sin órdenes. |
| 9:31:00 | Se amplía el pool de 20 a 60 por réplica, con reinicio. |
| 9:33 – 9:36 | Alivio breve (p95 de 610 ms) y recaída: 116 de 120 conexiones en espera de bloqueo, p95 de 5.000 ms. |
| 9:44:00 | La cuenta 1101-0900 suma 6.710 abonos recibidos y 2.640 confirmados. |
| 9:52:00 | El cliente suspende su recaudo. En 41 s no queda ninguna conexión en espera de bloqueo. |
| 9:53:00 | Normalidad: 118 abonos/s, p95 de 41 ms. |
| 10:30:00 | 31.046 abonos sin confirmar; empieza el reproceso manual. |
| 4:10 p. m. | Conciliación encuentra 318 depósitos sin retención, todos de la cuenta 1101-0900. |

## Causa de los abonos sin confirmar

1. La transacción bloqueaba la cuenta y esperaba a la CDJ (~0,9 s). Los abonos de una misma cuenta se atienden de a
   uno, así que la cuenta no podía pasar de **~1,07 abonos/s** (1 / 0,933 s), en cualquier número de réplicas.
2. Llegaban **2,6 abonos/s** (156/min). La cola crecía sin límite y los reintentos la alimentaban.
   El registro lo confirma: 2.640 confirmados en 44 min son 1,0 por segundo.
3. Cada abono en cola ocupaba una conexión mientras esperaba. Se agotaron las 40.
4. Los demás clientes no esperaban un bloqueo, sino una conexión. Por eso casi todos los afectados no tenían órdenes.

## Causa de los 318 depósitos

Un ROLLBACK deshace la base de datos, pero no una llamada HTTP ya enviada. Con AB-90417 se ve completo: b20d-77 sale a
las 9:04:07.856, el ROLLBACK ocurre a las 9:04:08.430 y el reintento usa una referencia nueva, e94a-12. Para la CDJ eran
dos solicitudes distintas, así que su control de repetidos no podía actuar.

## Hipótesis descartadas

| Hipótesis | Evidencia en contra |
|---|---|
| Faltaba capacidad para el volumen de nómina | 109/s durante la falla; 112/s y 118/s con p95 de 38 y 41 ms antes y después. |
| PostgreSQL estaba saturado | CPU 7 %, disco 3 %, consulta más lenta de 5 ms sin contar esperas. |
| La JVM o el recolector de basura | CPU 11 %, heap 41 %, pausa máxima de 19 ms. |
| La CDJ se degradó | p50 de 905 ms y p95 de 2.760 ms, su latencia habitual; ninguna respuesta 503. |
| El pool era pequeño | Con 120 conexiones, 116 quedaron en espera de bloqueo. El alivio de las 9:33 coincide con el reinicio, que vació la cola. |
| La CDJ duplicó depósitos | b20d-77 y e94a-12 son referencias distintas, generadas por el banco. |

## Por qué no se detectó antes

La prueba de carga aprobada repartía 150 abonos/s en 10.000 cuentas: 0,015 por segundo en cada una. Nunca hubo dos
abonos compitiendo por la misma cuenta.

## Quejas de clientes con dos cuentas de ahorros

**Limitación de evidencia:** el registro no tiene ninguna línea sobre esos clientes, así que no permite establecer la
causa. Las hipótesis son dos: que el monto inembargable se aplicara a cada
cuenta y no a la suma (retiene de menos), o que dos abonos simultáneos en cuentas distintas leyeran una suma
desactualizada (retiene de más o de menos). Para confirmarlo hacen falta el código de 2.4.1 y los casos de la
Defensoría. La nueva solución evita ambas situaciones, pero no se puede afirmar que fueran la causa.

## Cómo lo previene esta solución

| Problema | Prevención | Dónde | Prueba |
|---|---|---|---|
| CDJ dentro de la transacción | El abono solo guarda la retención PENDIENTE; otro proceso la consigna | `AbonoServicio`, `Consignador` | `carga/ejecutar.sh` |
| Una cuenta agota el pool | Transacción sin llamadas externas; máximo 2 s de espera por bloqueo o conexión y 3 s por consulta; al vencer responde 503 | `application.yml`, `ErroresTransitorios` | `SaturacionTest`; carga con 10 abonos/s en una cuenta |
| Referencia nueva en cada intento | La referencia se crea y guarda con la retención | `MovimientoRepositorio.crearRetencion` | `ContratoCdjTest.noDisponible` |
| Envío con resultado desconocido | Se consulta antes de reenviar, respetando los 60 s de aparición | `Consignador.consignar` | `tardiaYConstituida`, `cortadaYNoConstituida` |
| Dos réplicas envían lo mismo | Reserva con `FOR UPDATE SKIP LOCKED` y vencimiento | `ConsignacionRepositorio.reservar` | `trabajadoresSimultaneos`, en una sola JVM; no se probó con dos réplicas |
| Reintento del Núcleo | `idAbono` único; se devuelve el resultado original | `V1__esquema.sql`, `AbonoServicio` | `ApiTest.mismoAbonoALaVez` |
| Dos cuentas de ahorros | Se bloquean todas las cuentas del cliente y se compara la suma | `CuentaRepositorio`, `ReglamentoEmbargos` | `ApiTest.dosCuentasALaVez` |
| Prueba de carga irreal | El escenario incluye una cuenta caliente embargada | `carga/abonos.js` | — |
