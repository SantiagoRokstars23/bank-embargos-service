ALTER TABLE movimiento
    ADD COLUMN numero_deposito    text,
    ADD COLUMN motivo_rechazo     text,
    ADD COLUMN intentos           int         NOT NULL DEFAULT 0,
    -- Último envío cuyo resultado puede ser desconocido. NULL: la CDJ nunca pudo haberlo constituido.
    ADD COLUMN ultimo_envio_en    timestamptz,
    -- También es el plazo de la reserva: si la réplica se cae, otra retoma la retención al vencer.
    ADD COLUMN proximo_intento_en timestamptz NOT NULL DEFAULT now();

CREATE INDEX movimiento_por_consignar ON movimiento (proximo_intento_en) WHERE estado_deposito = 'PENDIENTE';
