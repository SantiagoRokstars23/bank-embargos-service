-- 10.000 clientes con una cuenta; el 0,4 % tiene una orden vigente, como el 15 de diciembre.
INSERT INTO cuenta SELECT 'C-' || lpad(i::text, 6, '0'), 'C' || i, 'CC ' || (500000000 + i), 'CORRIENTE', 0
FROM generate_series(1, 10000) i;
INSERT INTO orden (oficio, documento, tipo, valor, retenido, estado)
SELECT 'CARGA-' || i, 'CC ' || (500000000 + i), 'EJECUTIVA', 1000000000, 0, 'VIGENTE'
FROM generate_series(250, 10000, 250) i;
-- Cuenta caliente con orden vigente: cada abono genera una retención.
INSERT INTO cuenta VALUES ('CALIENTE-1', 'CAL', 'CC 600000001', 'CORRIENTE', 0);
INSERT INTO orden (oficio, documento, tipo, valor, retenido, estado)
VALUES ('CARGA-CALIENTE', 'CC 600000001', 'EJECUTIVA', 1000000000000, 0, 'VIGENTE');
ANALYZE;
