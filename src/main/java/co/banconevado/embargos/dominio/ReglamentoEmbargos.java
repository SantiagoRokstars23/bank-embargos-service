package co.banconevado.embargos.dominio;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Artículos 6 a 9 del reglamento. Cálculo puro: no conoce la base de datos ni la web. */
public class ReglamentoEmbargos {

    private static final Comparator<Cuenta> CORRIENTES_PRIMERO_Y_MAYOR_SALDO =
            Comparator.comparing((Cuenta c) -> c.tipo() == TipoCuenta.AHORROS)
                    .thenComparing(Comparator.comparingLong(Cuenta::saldoDisponible).reversed())
                    .thenComparing(Cuenta::numero);

    private static final Comparator<Orden> ALIMENTOS_PRIMERO_Y_LLEGADA =
            Comparator.comparing((Orden o) -> o.tipo() == TipoOrden.EJECUTIVA)
                    .thenComparingLong(Orden::secuencia);

    private final long montoInembargable;

    public ReglamentoEmbargos(long montoInembargable) {
        this.montoInembargable = montoInembargable;
    }

    /** Artículo 7. Recibe todas las cuentas del cliente. */
    public List<Retencion> alRegistrarOrden(Orden orden, List<Cuenta> cuentasDelCliente) {
        long faltante = orden.faltante();
        long excedente = excedenteDeAhorros(cuentasDelCliente);
        List<Retencion> retenciones = new ArrayList<>();
        for (Cuenta cuenta : cuentasDelCliente.stream().sorted(CORRIENTES_PRIMERO_Y_MAYOR_SALDO).toList()) {
            boolean protegida = aplicaMontoInembargable(orden, cuenta);
            long valor = Math.min(faltante, cuenta.saldoDisponible());
            if (protegida) {
                valor = Math.min(valor, excedente);
            }
            if (valor > 0) {
                retenciones.add(new Retencion(orden.oficio(), cuenta.numero(), valor));
                faltante -= valor;
                excedente -= protegida ? valor : 0;
            }
        }
        return retenciones;
    }

    /** Artículo 8. Las cuentas del cliente ya incluyen el abono en el saldo. */
    public List<Retencion> alRecibirAbono(String numeroCuenta, long abono, List<Cuenta> cuentasDelCliente,
                                          List<Orden> ordenesVigentes) {
        Cuenta cuenta = cuentasDelCliente.stream().filter(c -> c.numero().equals(numeroCuenta)).findFirst()
                .orElseThrow();
        long porDestinar = abono;
        long excedente = excedenteDeAhorros(cuentasDelCliente);
        List<Retencion> retenciones = new ArrayList<>();
        for (Orden orden : ordenesVigentes.stream().sorted(ALIMENTOS_PRIMERO_Y_LLEGADA).toList()) {
            long valor = Math.min(porDestinar, orden.faltante());
            if (aplicaMontoInembargable(orden, cuenta)) {
                valor = Math.min(valor, excedente);
            }
            if (valor > 0) {
                retenciones.add(new Retencion(orden.oficio(), numeroCuenta, valor));
                porDestinar -= valor;
                // Toda retención en ahorros, también la de alimentos, reduce la suma que protege el artículo 6.
                excedente -= cuenta.tipo() == TipoCuenta.AHORROS ? valor : 0;
            }
        }
        return retenciones;
    }

    private static boolean aplicaMontoInembargable(Orden orden, Cuenta cuenta) {
        return orden.tipo() == TipoOrden.EJECUTIVA && cuenta.tipo() == TipoCuenta.AHORROS;
    }

    /** Artículo 6: el monto es uno por cliente, contra la suma de todas sus cuentas de ahorros. */
    private long excedenteDeAhorros(List<Cuenta> cuentas) {
        long suma = cuentas.stream().filter(c -> c.tipo() == TipoCuenta.AHORROS)
                .mapToLong(Cuenta::saldoDisponible).sum();
        return Math.max(0, suma - montoInembargable);
    }
}
