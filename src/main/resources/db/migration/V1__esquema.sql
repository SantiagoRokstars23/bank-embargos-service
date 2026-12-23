CREATE TABLE cuenta (
    numero           text   PRIMARY KEY,
    cliente          text   NOT NULL,
    documento        text   NOT NULL,
    tipo             text   NOT NULL CHECK (tipo IN ('AHORROS', 'CORRIENTE')),
    saldo_disponible bigint NOT NULL CHECK (saldo_disponible >= 0)
);
CREATE INDEX cuenta_documento ON cuenta (documento);

CREATE TABLE orden (
    oficio    text        PRIMARY KEY,
    secuencia bigint      GENERATED ALWAYS AS IDENTITY UNIQUE,
    documento text        NOT NULL,
    tipo      text        NOT NULL CHECK (tipo IN ('EJECUTIVA', 'ALIMENTOS')),
    valor     bigint      NOT NULL CHECK (valor > 0),
    retenido  bigint      NOT NULL CHECK (retenido BETWEEN 0 AND valor),
    estado    text        NOT NULL CONSTRAINT orden_estado_valido CHECK (estado IN ('VIGENTE', 'CUMPLIDA')),
    creada_en timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT orden_cumplida_si_completa CHECK ((estado = 'CUMPLIDA') = (retenido = valor))
);
CREATE INDEX orden_vigente ON orden (documento) WHERE estado = 'VIGENTE';

-- Un movimiento es un abono o una retención. La retención PENDIENTE es también la cola hacia la CDJ.
CREATE TABLE movimiento (
    id               bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tipo             text        NOT NULL CHECK (tipo IN ('ABONO', 'RETENCION')),
    cuenta           text        NOT NULL REFERENCES cuenta,
    valor            bigint      NOT NULL CHECK (valor > 0),
    creado_en        timestamptz NOT NULL DEFAULT now(),
    id_abono         text,
    valor_retenido   bigint,
    saldo_resultante bigint,
    oficio           text        REFERENCES orden,
    referencia       uuid        UNIQUE,
    estado_deposito  text        CHECK (estado_deposito IN ('PENDIENTE', 'CONSTITUIDO', 'RECHAZADO')),
    CONSTRAINT movimiento_completo CHECK (
        (tipo = 'ABONO' AND id_abono IS NOT NULL AND valor_retenido IS NOT NULL AND saldo_resultante IS NOT NULL)
        OR (tipo = 'RETENCION' AND oficio IS NOT NULL AND referencia IS NOT NULL AND estado_deposito IS NOT NULL))
);
CREATE UNIQUE INDEX movimiento_abono_unico ON movimiento (id_abono) WHERE tipo = 'ABONO';
CREATE INDEX movimiento_oficio ON movimiento (oficio) WHERE tipo = 'RETENCION';
