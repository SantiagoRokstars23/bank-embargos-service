# Riesgos técnicos

| # | Riesgo | Probabilidad | Impacto | Mitigación actual | Qué falta |
|---|---|---|---|---|---|
| R-01 | El monto inembargable cambia en 2027 y el servicio sigue usando el de 2026 | Alta | Alto: retenciones ilegales desde el 1 de enero | Está en configuración (`embargos.monto-inembargable`), no en el código | Tabla con vigencia por fecha y un responsable de actualizarla |
| R-02 | Un depósito queda RECHAZADO (422): el dinero está retenido y no consignado | Media | Alto: incumple con el juzgado y afecta al cliente | Estado visible en `GET /ordenes/{oficio}`, motivo guardado y alerta en el registro | Que el banco defina si se corrige y reenvía o se devuelve el dinero |
| R-03 | La CDJ no responde por muchas horas y se incumple el plazo de 24 h | Baja | Alto | Reintentos sin límite, como máximo cada 15 min; el cierre de 8 a 10 p. m. cabe con holgura; alerta a las 20 h | Conectar la alerta al sistema de monitoreo |
| R-04 | Se acumulan retenciones: 8 trabajadores con ~1,1 s por depósito dan ~7 por segundo en cada réplica | Media | Medio: consignación más lenta; no afecta los abonos | La cola está en la base y se vacía después del pico; `trabajadores` es configurable | Métrica de tamaño y antigüedad de la cola |
| R-05 | Una cuenta supera por mucho los 10 abonos/s previstos | Baja | Alto: volverían las esperas por bloqueo | Transacción corta y tiempos máximos que liberan las conexiones; medido a 10/s | Límite de solicitudes simultáneas por cuenta |
| R-06 | Alguien llama al servicio sin pasar por el Gateway y falsifica `X-Consumidor` | Baja | Crítico: saldos y órdenes alterados | Las rutas no declaradas se niegan | Restringir la red al Gateway y usar mTLS o un token firmado |
| R-07 | Datos personales expuestos: la cuenta viaja en la URL y el documento está en claro en la base | Media | Alto: Ley 1581 | El servicio enmascara sus registros, con prueba automática | Enmascarar en el Gateway y cifrar la base y sus respaldos |
| R-08 | La réplica se pausa entre marcar el envío y hacerlo, y otra retoma la retención | Muy baja | Medio: posible doble envío | Reserva de 2 min; la referencia repetida es la misma y la CDJ la reconoce durante 30 min; alerta si hay más de un depósito | Conciliación diaria contra la CDJ |
| R-09 | La tabla `movimiento` crece ~10 millones de filas al día con 120 abonos/s sostenidos | Alta | Medio: respaldos y mantenimiento lentos | Índices parciales: la cola solo indexa lo pendiente | Partición por mes y política de archivo |
| R-10 | El saldo está en este servicio y el Núcleo también mueve dinero (retiros) que aquí no se informa | Media | Alto: retenciones sobre un saldo desactualizado | Fuera del alcance: el contrato solo informa abonos | Definir con el Núcleo quién es el dueño del saldo |
