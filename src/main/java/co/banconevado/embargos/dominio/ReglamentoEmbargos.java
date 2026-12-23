package co.banconevado.embargos.dominio;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Artículos 6 a 9 del reglamento. Cálculo puro: no conoce la base de datos ni la web. */
public class ReglamentoEmbargos {

    private static final Comparator<CuentaRecord> CORRIENTES_PRIMERO_Y_MAYOR_SALDO =
            Comparator.comparing((CuentaRecord c) -> c.tipo() == TipoCuentaEnum.AHORROS)
                    .thenComparing(Comparator.comparingLong(CuentaRecord::saldoDisponible).reversed())
                    .thenComparing(CuentaRecord::numero);

    private static final Comparator<OrdenRecord> ALIMENTOS_PRIMERO_Y_LLEGADA =
            Comparator.comparing((OrdenRecord o) -> o.tipo() == TipoOrdenEnum.EJECUTIVA)
                    .thenComparingLong(OrdenRecord::secuencia);

    private final long montoInembargable;

    public ReglamentoEmbargos(long montoInembargable) {
        this.montoInembargable = montoInembargable;
    }

    /** Artículo 7. Recibe todas las cuentas del cliente. */
    public List<RetencionRecord> alRegistrarOrden(OrdenRecord orden, List<CuentaRecord> cuentasDelCliente) {
        long faltante = orden.faltante();
        long excedente = excedenteDeAhorros(cuentasDelCliente);
        List<RetencionRecord> retenciones = new ArrayList<>();
        for (CuentaRecord cuenta : cuentasDelCliente.stream().sorted(CORRIENTES_PRIMERO_Y_MAYOR_SALDO).toList()) {
            boolean protegida = aplicaMontoInembargable(orden, cuenta);
            long valor = Math.min(faltante, cuenta.saldoDisponible());
            if (protegida) {
                valor = Math.min(valor, excedente);
            }
            if (valor > 0) {
                retenciones.add(new RetencionRecord(orden.oficio(), cuenta.numero(), valor));
                faltante -= valor;
                excedente -= protegida ? valor : 0;
            }
        }
        return retenciones;
    }

    /** Artículo 8. Las cuentas del cliente ya incluyen el abono en el saldo. */
    public List<RetencionRecord> alRecibirAbono(String numeroCuenta, long abono, List<CuentaRecord> cuentasDelCliente,
                                          List<OrdenRecord> ordenesVigentes) {
        CuentaRecord cuenta = cuentasDelCliente.stream().filter(c -> c.numero().equals(numeroCuenta)).findFirst()
                .orElseThrow();
        long porDestinar = abono;
        long excedente = excedenteDeAhorros(cuentasDelCliente);
        List<RetencionRecord> retenciones = new ArrayList<>();
        for (OrdenRecord orden : ordenesVigentes.stream().sorted(ALIMENTOS_PRIMERO_Y_LLEGADA).toList()) {
            long valor = Math.min(porDestinar, orden.faltante());
            if (aplicaMontoInembargable(orden, cuenta)) {
                valor = Math.min(valor, excedente);
            }
            if (valor > 0) {
                retenciones.add(new RetencionRecord(orden.oficio(), numeroCuenta, valor));
                porDestinar -= valor;
                // Toda retención en ahorros, también la de alimentos, reduce la suma que protege el artículo 6.
                excedente -= cuenta.tipo() == TipoCuentaEnum.AHORROS ? valor : 0;
            }
        }
        return retenciones;
    }

    private static boolean aplicaMontoInembargable(OrdenRecord orden, CuentaRecord cuenta) {
        return orden.tipo() == TipoOrdenEnum.EJECUTIVA && cuenta.tipo() == TipoCuentaEnum.AHORROS;
    }

    /** Artículo 6: el monto es uno por cliente, contra la suma de todas sus cuentas de ahorros. */
    private long excedenteDeAhorros(List<CuentaRecord> cuentas) {
        long suma = cuentas.stream().filter(c -> c.tipo() == TipoCuentaEnum.AHORROS)
                .mapToLong(CuentaRecord::saldoDisponible).sum();
        return Math.max(0, suma - montoInembargable);
    }
}
