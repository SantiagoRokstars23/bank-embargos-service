# Registro de decisiones — DS-BE-20261222-kyc3
Inicio: 12:07 · Fin de la Parte 1: 12:28 · Fin: 13:57

## Supuestos
| # | Supuesto | Por qué lo asumí | Qué cambiaría si es falso |
|---|---|---|---|
| S-1 | El mismo oficio con otros datos (S11) responde 409 `OFICIO_EN_CONFLICTO` y no modifica la orden | El contrato solo define la repetición igual. Cambiar el valor de un mandato judicial en silencio es peligroso | Si es una corrección del juzgado, haría falta una operación de modificación |
| S-2 | El mismo `idAbono` con otra cuenta u otro valor responde 409 | El Núcleo garantiza que es único: si difiere, hay un error que no se debe ocultar | Se devolvería el resultado original sin comparar |
| S-3 | Un depósito rechazado (422) no devuelve el dinero ni cambia lo retenido. La orden puede verse CUMPLIDA con un depósito RECHAZADO | El reglamento no autoriza devolverlo y el mandato sigue vigente. Ver "Qué pasa con un depósito rechazado" | Se agregaría un movimiento de reverso y se reabriría la orden |
| S-4 | La repetición de un abono devuelve el saldo de aquel momento, no el actual | El contrato pide "el resultado original" | Se leería el saldo actual en la repetición |
| S-5 | `valorRetenido` de un abono es la suma retenida para todas las órdenes | En S08 un abono alimenta dos órdenes y el contrato tiene un solo campo | La respuesta tendría un desglose por orden |
| S-6 | Si dos cuentas tienen el mismo saldo, se retiene primero de la de menor número | El artículo 7 no define el desempate y el resultado debe ser predecible | Cambia un comparador en `ReglamentoEmbargos` |
| S-7 | Si la base está ocupada o sin conexión, se responde 503; un error inesperado sigue siendo 500 | El contrato no lo cubre. El enunciado dice que el Núcleo repite el `idAbono` cuando corta a los 5 s; supongo que también repite ante un 503 | Se usaría otro código acordado con el Núcleo |

### Qué pasa con un depósito rechazado (S-3)
- **Hoy:** queda RECHAZADO, no se reintenta, el motivo se guarda en `movimiento.motivo_rechazo` y se escribe una línea de ALERTA. `GET /ordenes/{oficio}` muestra el estado, pero no el motivo.
- **Límite:** nada obliga a que alguien lo atienda. Un rechazo no cumple el requisito de consignar en 24 horas "sin intervención manual": los datos hay que corregirlos.
- **Propuesta, no implementada:** el área de embargos es la responsable; una consulta diaria lista los RECHAZADO; al corregir el dato, la retención vuelve a PENDIENTE **con la misma referencia**. Si el banco decide devolver el dinero, haría falta un movimiento de reverso.

## Decisiones

### D-01 La CDJ se llama fuera de la transacción del abono
- **Tema:** arquitectura
- **Contexto:** la CDJ tarda 900 ms (p50) y hasta 12 s (p99); el abono debe responder en 300 ms.
- **Alternativas consideradas:** (a) llamar dentro de la transacción: respuesta con depósito confirmado, pero es la causa del incidente. (b) Llamar después del COMMIT en la misma solicitud: no bloquea, pero supera los 300 ms y se pierde si la réplica se reinicia. (c) Guardar PENDIENTE y consignar en segundo plano.
- **Decisión:** (c).
- **Por qué:** hay 24 horas para consignar y solo 300 ms para responder.
- **Consecuencias y trade-offs:** el depósito aparece después; se necesita un proceso que lo complete.
- **Dónde se ve:** `AbonoServicio`, `Consignador`.

### D-02 La tabla de movimientos es la cola
- **Tema:** patrón
- **Contexto:** la retención y su envío pendiente deben guardarse juntos o no guardarse.
- **Alternativas consideradas:** (a) Kafka o RabbitMQ: más capacidad, pero otra infraestructura y el problema de escribir en dos sistemas. (b) Tabla outbox separada: patrón conocido, pero repite datos y agrega una cuarta entidad. (c) Usar la retención PENDIENTE como cola.
- **Decisión:** (c). Campos: `estado_deposito` es el estado; `proximo_intento_en` es la hora del próximo intento y el vencimiento de la reserva; `intentos` cuenta y además identifica la reserva, para que un trabajador atrasado no pise a otro; `ultimo_envio_en` indica si hubo un envío de resultado desconocido; `referencia`, `numero_deposito` y `motivo_rechazo` guardan la relación con la CDJ.
- **Por qué:** saldo, orden y retención pendiente se guardan en una sola transacción: o quedan todos o ninguno. Con el 0,4 % de abonos con retención, el volumen normal es bajo.
- **Consecuencias y trade-offs:** consultas periódicas a la base, baratas por el índice parcial. Una réplica consigna unas 7 retenciones por segundo; con más, la cola crece y se vacía después (R-04). La base no obliga a que un CONSTITUIDO tenga `numero_deposito`: lo asegura el código.
- **Dónde se ve:** `V2__consignacion.sql`, `ConsignacionRepositorio.reservar`.

### D-03 Bloquear todas las cuentas del cliente en orden fijo
- **Tema:** datos
- **Contexto:** el monto inembargable depende de la suma de los ahorros del cliente; dos abonos simultáneos en cuentas distintas la alteran.
- **Alternativas consideradas:** (a) bloquear solo la cuenta del abono: más paralelismo, pero la suma puede quedar desactualizada. (b) Bloqueo optimista con versión: sin esperas, pero muchos reintentos en una cuenta con 10 abonos/s. (c) Aislamiento SERIALIZABLE: correcto, con el mismo problema de reintentos. (d) `FOR UPDATE` sobre todas las cuentas, por número.
- **Decisión:** (d).
- **Por qué:** es correcto y predecible; el orden fijo evita interbloqueos.
- **Consecuencias y trade-offs:** los abonos de un mismo cliente se atienden de a uno. Medido con 10/s en una cuenta, con la JVM caliente: p95 de 42 a 59 ms en tres ejecuciones.
- **Dónde se ve:** `CuentaRepositorio`, `ApiTest.dosCuentasALaVez`.

### D-04 Referencia única y permanente por retención
- **Tema:** diseño
- **Contexto:** los 318 depósitos sobrantes surgieron de generar una referencia por intento.
- **Alternativas consideradas:** (a) generarla al enviar: simple, pero repite el error. (b) Derivarla de `idAbono` y oficio: reproducible, pero las retenciones al registrar una orden no tienen abono. (c) UUID guardado con la retención.
- **Decisión:** (c).
- **Por qué:** sobrevive a reinicios y sirve para los dos orígenes de una retención.
- **Consecuencias y trade-offs:** el UUID no dice nada a simple vista; se busca por la tabla.
- **Dónde se ve:** `MovimientoRepositorio.crearRetencion`.

### D-05 Consultar antes de reenviar un envío incierto
- **Tema:** patrón
- **Contexto:** la CDJ reconoce una referencia repetida solo durante 30 minutos, y un depósito tarda hasta 60 s en aparecer en la consulta.
- **Alternativas consideradas:** (a) reenviar siempre con la misma referencia: seguro solo durante 30 minutos, y el cierre diario dura dos horas. (b) No reenviar y revisar a mano: incumple "sin intervención manual". (c) Consultar y reenviar solo si está vacía y pasaron 90 s.
- **Decisión:** (c), siempre con la misma referencia: ningún camino genera otra. Un 503 no necesita consulta, porque la CDJ garantiza que no lo constituyó, salvo que antes haya quedado otro envío incierto.
- **Por qué:** no depende de la ventana de 30 minutos, que el cierre diario de dos horas supera. Los 90 s cubren los 60 s de aparición, hasta 15 s de envío y un margen.
- **Consecuencias y trade-offs:** un envío incierto tarda al menos 90 s en resolverse, aceptable con 24 h de plazo. Queda un caso extremo: una réplica pausada más de 30 minutos justo antes de enviar podría duplicar (R-08). La CDJ simulada no reproduce la ventana de 30 minutos; las pruebas verifican que se consulta antes de reenviar y que la referencia no cambia.
- **Dónde se ve:** `Consignador.consignar`, `ContratoCdjTest`.

### D-06 Reserva con vencimiento para las dos réplicas
- **Tema:** operación
- **Contexto:** dos réplicas que pueden reiniciarse en cualquier momento.
- **Alternativas consideradas:** (a) elegir una réplica líder: un solo consumidor, pero más piezas y una pausa al cambiar de líder. (b) Mantener la fila bloqueada durante el envío: simple, pero ocupa una conexión mientras responde la CDJ, como en el incidente. (c) Reservar por 2 minutos con `SKIP LOCKED`.
- **Decisión:** (c).
- **Por qué:** si una réplica cae, otra retoma sola, y ninguna conexión espera a la CDJ.
- **Consecuencias y trade-offs:** una retención interrumpida espera hasta 2 minutos. Probado con 12 tareas simultáneas en una JVM; no con dos réplicas ni con una reserva vencida por una caída.
- **Dónde se ve:** `ConsignacionRepositorio`, `ContratoCdjTest.trabajadoresSimultaneos`.

### D-07 Tiempo máximo de 15 s hacia la CDJ y espera creciente
- **Tema:** rendimiento
- **Contexto:** p99 de 12 s; cierre diario de 8 a 10 p. m.
- **Alternativas consideradas:** (a) 3 a 5 s: libera antes al trabajador, pero crea muchos resultados inciertos. (b) Sin límite: un trabajador podría quedar ocupado para siempre. (c) 15 s, con esperas de 90 s a 15 min y sin límite de intentos.
- **Decisión:** (c). No programé el horario de cierre: el 503 ya lo informa y la regla seguiría válida si cambia.
- **Por qué:** nadie espera esta respuesta, así que conviene reducir la incertidumbre.
- **Consecuencias y trade-offs:** hasta 15 min de demora después de que la CDJ reabre.
- **Dónde se ve:** `application.yml`, `Consignador.espera`.

### D-08 Idempotencia del abono en la base de datos
- **Tema:** diseño
- **Contexto:** el Núcleo repite hasta tres veces y puede caer en otra réplica.
- **Alternativas consideradas:** (a) memoria: rápida, pero no se comparte entre réplicas ni sobrevive a reinicios. (b) Redis: compartida, pero puede quedar distinta de la base. (c) Índice único y resultado guardado en la misma transacción.
- **Decisión:** (c).
- **Por qué:** el abono y su marca de aplicado se guardan juntos.
- **Consecuencias y trade-offs:** una consulta más por abono.
- **Dónde se ve:** `V1__esquema.sql`, `ApiTest.mismoAbonoALaVez`.

### D-09 PostgreSQL también en desarrollo y pruebas
- **Tema:** pruebas
- **Contexto:** la solución depende de `FOR UPDATE`, `SKIP LOCKED` e índices parciales.
- **Alternativas consideradas:** (a) H2: rápida y sin Docker, pero no reproduce esos bloqueos. (b) Repositorios en memoria: rápidos, pero no prueban la concurrencia. (c) PostgreSQL con Testcontainers.
- **Decisión:** (c).
- **Por qué:** el incidente fue de bloqueos; probarlo sin ellos no demuestra nada.
- **Consecuencias y trade-offs:** las pruebas necesitan Docker y tardaron 1 min 45 s en un clon limpio.
- **Dónde se ve:** `BaseIntegracion`.

### D-10 Reglamento como cálculo puro
- **Tema:** arquitectura
- **Contexto:** las reglas son lo más delicado y lo más probable de cambiar.
- **Alternativas consideradas:** (a) reglas en SQL: menos viajes a la base, pero difíciles de probar y leer. (b) Arquitectura hexagonal completa: aislamiento total, pero demasiadas interfaces para tres endpoints. (c) Una clase sin dependencias y capas simples.
- **Decisión:** (c).
- **Por qué:** se prueba en milisegundos y un junior la encuentra rápido.
- **Consecuencias y trade-offs:** los servicios dependen directamente de los repositorios.
- **Dónde se ve:** `ReglamentoEmbargos`, `ReglamentoEmbargosTest`.

### D-11 SQL explícito con DatabaseClient
- **Tema:** stack
- **Contexto:** WebFlux exige acceso reactivo a los datos.
- **Alternativas consideradas:** (a) JPA: conocido, pero bloquea los hilos. (b) Repositorios de Spring Data R2DBC: menos código en lo simple, pero los bloqueos y reservas igual requieren SQL. (c) `DatabaseClient`.
- **Decisión:** (c). Flyway usa JDBC, pero solo al arrancar, antes de recibir solicitudes.
- **Por qué:** los bloqueos quedan a la vista de quien lee.
- **Consecuencias y trade-offs:** la conversión de filas es manual.
- **Dónde se ve:** `persistencia`, `ConsignacionRepositorio`.

### D-12 Datos personales y credencial
- **Tema:** seguridad
- **Contexto:** Ley 1581 y credencial fuera del repositorio.
- **Alternativas consideradas:** (a) filtro que enmascara con expresiones regulares: cubre todo, pero falla con formatos nuevos. (b) No registrar nada: seguro, pero imposible de operar. (c) Enmascarar en el origen y no registrar rutas ni mensajes de excepción.
- **Decisión:** (c). `CDJ_API_KEY` llega por variable de entorno; si falta, el servicio no arranca.
- **Por qué:** lo que no se escribe no se filtra, y una prueba lo verifica.
- **Consecuencias y trade-offs:** diagnosticar un error inesperado da menos detalle. El documento sigue en claro en la base.
- **Dónde se ve:** `Enmascarar`, `ManejadorErrores`, `ContratoCdjTest.registrosSinDatosPersonales`.

### D-13 Autorización con un filtro
- **Tema:** seguridad
- **Contexto:** el Gateway ya autentica y envía `X-Consumidor`.
- **Alternativas consideradas:** (a) Spring Security: estándar, pero excesivo para comparar un encabezado. (b) Validar en cada controlador: explícito, pero fácil de olvidar. (c) Un filtro que niega lo no declarado.
- **Decisión:** (c). Única excepción: `/actuator/` (salud y métricas) responde sin el encabezado.
- **Por qué:** una ruta con un prefijo nuevo queda negada hasta declararla, y se decide antes de leer el cuerpo. Lo que se agregue bajo `/ordenes/` o `/cuentas/` hereda el permiso de ese prefijo.
- **Consecuencias y trade-offs:** el encabezado **autoriza, pero no autentica**: quien llegue directo al servicio puede escribirlo. Por eso es requisito de despliegue que solo el Gateway tenga acceso de red, que el Gateway reemplace cualquier `X-Consumidor` recibido y que `/actuator/` no se publique. Nada de eso lo garantiza este repositorio (R-06).
- **Dónde se ve:** `ConsumidorFilter`.

### D-14 Pool de 20 conexiones y límites de espera
- **Tema:** rendimiento
- **Contexto:** en el incidente, las conexiones en espera dejaron sin servicio a los demás clientes.
- **Alternativas consideradas:** (a) ampliar el pool: ya se hizo el 15 de diciembre y no resolvió nada. (b) Un pool aparte para cuentas embargadas: aísla, pero hay que consultar antes de elegirlo. (c) Mantener 20 y limitar las esperas: 2 s por bloqueo o conexión y 3 s por consulta.
- **Decisión:** (c). El 503 se da solo si venció la espera de un bloqueo, de una conexión o de una consulta, si hubo un interbloqueo o si no hay conexión con la base. Lo demás es 500.
- **Por qué:** el problema era cuánto se retenía cada conexión, no cuántas había. No medí el uso del pool de forma continua: en un muestreo durante el calentamiento vi 14 sesiones activas de 20, así que no afirmo que sobren.
- **Consecuencias y trade-offs:** en un pico extremo, algunos abonos reciben 503 y deben repetirse. Los límites son por paso: sumados podrían pasar de 5 s. En ese caso el Núcleo corta, y repetir el `idAbono` es seguro.
- **Dónde se ve:** `application.yml`, `ErroresTransitorios`, `SaturacionTest`.

### D-15 Prueba de carga con una cuenta caliente
- **Tema:** pruebas
- **Contexto:** la prueba de la versión 2.4.1 repartía la carga y no detectó el problema.
- **Alternativas consideradas:** (a) carga uniforme: más simple, pero es la que falló. (b) Solo la cuenta caliente: prueba el bloqueo, no el efecto en los demás. (c) 110/s repartidos más 10/s en una cuenta embargada.
- **Decisión:** (c), con k6 a ritmo constante, que no baja la carga si el servicio se demora.
- **Por qué:** reproduce lo que la prueba anterior no tenía: una cuenta caliente embargada y una CDJ lenta. No reproduce las dos réplicas, los cortes y reintentos del Núcleo ni un p99 de 12 s (el simulado ronda 4,5 s por cálculo).
- **Consecuencias y trade-offs:** dura 45 s, en un solo equipo y con una réplica. Con solo 10 s de calentamiento falló dos de tres veces; se usan 30 s y el arranque en frío queda como riesgo (R-11).
- **Dónde se ve:** `carga/`, README.

### D-16 El estado de la orden se guarda
- **Tema:** datos
- **Contexto:** el estado se puede deducir de lo retenido, pero pronto habrá órdenes levantadas.
- **Alternativas consideradas:** (a) calcularlo siempre: nunca se contradice, pero no admite otros estados. (b) Guardarlo sin control: flexible, pero puede contradecir al valor. (c) Guardarlo con una restricción de la base.
- **Decisión:** (c).
- **Por qué:** permite la extensión pedida. El CHECK garantiza que, en cada fila, una orden esté CUMPLIDA si y solo si `retenido` iguala `valor`.
- **Consecuencias y trade-offs:** cada estado nuevo requiere una migración. El CHECK no comprueba que `retenido` sume las retenciones de `movimiento` ni controla el paso de un estado a otro: eso depende de la transacción y del bloqueo de cuentas. La suma se verifica al final de la prueba de carga.
- **Dónde se ve:** `V1__esquema.sql`, `OrdenRecord.retener`, `GUIA-EXTENSION.md`.

### D-17 Sufijos Record y Enum en los nombres
- **Tema:** diseño
- **Contexto:** al leer un nombre conviene saber si es una clase con comportamiento, un dato inmutable o una lista de valores.
- **Alternativas consideradas:** (a) sin sufijo: es lo habitual en Java y da nombres más cortos, pero hay que abrir el archivo para saber qué es. (b) Separar por paquetes: ordena, pero no se ve en el punto de uso. (c) Terminar en `Record` o `Enum`.
- **Decisión:** (c), en todos los records y enums, también los internos.
- **Por qué:** es la convención con la que trabajo y se reconoce el tipo de un vistazo.
- **Consecuencias y trade-offs:** nombres más largos; si un record pasa a ser clase, hay que renombrarlo.
- **Dónde se ve:** `dominio`, por ejemplo `OrdenRecord` y `EstadoOrdenEnum`.

### D-18 Suspender la consignación si la CDJ rechaza la credencial
- **Tema:** operación
- **Contexto:** con un 401 o 403 ningún envío funcionará hasta corregir la configuración. Antes se reintentaba con simples avisos.
- **Alternativas consideradas:** (a) seguir reintentando: se recupera sola, pero insiste con una credencial inválida y esconde el problema. (b) Detener el servicio: muy visible, pero dejaría de recibir abonos. (c) Suspender solo la consignación en esa réplica, con una alerta inmediata.
- **Decisión:** (c). Se reanuda al reiniciar con la credencial corregida.
- **Por qué:** los abonos no dependen de la CDJ, y las retenciones siguen PENDIENTES en la base.
- **Consecuencias y trade-offs:** requiere un reinicio. La alerta sale una vez por arranque y, mientras está suspendida, no actúa la alerta de las 20 horas (R-12).
- **Dónde se ve:** `Consignador.suspender`, `CredencialCdjTest`.

## Qué probé y qué no
- **Probado:** reglamento (unitarias); S01 a S14, validaciones, permisos y concurrencia contra PostgreSQL real; contrato con la CDJ (201, 422, 503, tardía y cortada); datos personales en los registros; respuesta 503 con cuenta bloqueada y pool agotado, y repetición del `idAbono` después; suspensión por credencial inválida y recuperación; carga de 120 abonos/s con una réplica; la guía, aplicándola en una copia.
- **No probado:** dos réplicas como procesos separados (solo tareas simultáneas en una JVM), que otra réplica retome una reserva vencida, la ventana de 30 minutos de la CDJ, carga de varias horas y caída de PostgreSQL con abonos en curso. Prioricé lo que causó el incidente.

## Uso de IA
Usé Claude Code (Anthropic) durante toda la prueba, con los datos ficticios del enunciado y sin credenciales reales.

- **Para qué:** analizar el enunciado y el registro del incidente, proponer el diseño, escribir el código y las pruebas, ejecutar las mediciones y redactar los documentos, incluidas las decisiones y los supuestos de este archivo.
- **Qué incorporé:** el servicio, la integración con la CDJ, las pruebas, el escenario de carga y los cinco documentos.
- **Cómo se validó:** los resultados de S01 a S14 se calcularon a partir del reglamento antes de escribir el código y quedaron como pruebas; 35 pruebas automáticas, ejecutadas también desde un clon limpio; carga con k6; la guía de extensión, aplicada literalmente en una copia del proyecto. La IA ejecutó estas comprobaciones.
- **Qué se corrigió:**
  - La CDJ simulada para la carga respondía 500 por un error en su plantilla. Se detectó porque ningún depósito se constituía, aunque los tiempos eran buenos.
  - La prueba de carga falló dos veces con 10 s de calentamiento. Se investigó, se subió a 30 s y se publicaron todas las ejecuciones en el README.
  - El estado de la orden se deducía de lo retenido, lo que habría impedido levantar órdenes (D-16).
  - Una revisión crítica que pedí de este archivo encontró afirmaciones exageradas en D-02, D-05, D-13, D-14, D-15 y D-16, un supuesto que era una limitación (el antiguo S-8, hoy en `INCIDENTE.md`) y falta de seguimiento de los rechazos (S-3).
  - Esa revisión también detectó que la base ocupada respondía 500 y no 503, que las pruebas corrían sin los límites de espera reales y que una credencial inválida se reintentaba sin alertar. Aprobé esas correcciones y dejé como riesgo el 422 que no es JSON (R-13).
- **Qué adapté:** los nombres de records y enums, según mi convención (D-17).
- **Qué descarté:** Clean Architecture completa, con puertos e interfaces, que evalué después de tener la solución (D-10).

## Lo que dejé fuera y por qué
- Interfaz, despliegue y proveedores de autenticación: el enunciado los excluye.
- Reverso de retenciones rechazadas: el reglamento no lo define (S-3).
- Cifrado del documento en la base: requiere gestión de llaves; queda en R-07.
- Interruptor automático (circuit breaker) hacia la CDJ: la espera creciente y 8 trabajadores ya limitan la presión.

## Si tuviera más tiempo
1. Métricas de tamaño y antigüedad de la cola, con alertas.
2. Conciliación diaria automática contra la CDJ.
3. Monto inembargable con vigencia por fecha, antes del 1 de enero.
4. Límite de solicitudes simultáneas por cuenta.
