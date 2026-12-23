package co.banconevado.embargos.aplicacion;

import co.banconevado.embargos.aplicacion.NegocioException.CodigoEnum;
import co.banconevado.embargos.dominio.CuentaRecord;
import co.banconevado.embargos.dominio.OrdenRecord;
import co.banconevado.embargos.dominio.ReglamentoEmbargos;
import co.banconevado.embargos.dominio.RetencionRecord;
import co.banconevado.embargos.persistencia.CuentaRepositorio;
import co.banconevado.embargos.persistencia.MovimientoRepositorio;
import co.banconevado.embargos.persistencia.MovimientoRepositorio.AbonoRecord;
import co.banconevado.embargos.persistencia.OrdenRepositorio;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

/** La transacción solo toca la base de datos: ninguna llamada a la CDJ ocurre con cuentas bloqueadas. */
@Service
public class AbonoServicio {

    private final CuentaRepositorio cuentas;
    private final OrdenRepositorio ordenes;
    private final MovimientoRepositorio movimientos;
    private final ReglamentoEmbargos reglamento;
    private final TransactionalOperator transaccion;

    public AbonoServicio(CuentaRepositorio cuentas, OrdenRepositorio ordenes, MovimientoRepositorio movimientos,
                         ReglamentoEmbargos reglamento, TransactionalOperator transaccion) {
        this.cuentas = cuentas;
        this.ordenes = ordenes;
        this.movimientos = movimientos;
        this.reglamento = reglamento;
        this.transaccion = transaccion;
    }

    public Mono<AbonoRecord> recibir(String numeroCuenta, String idAbono, long valor) {
        return cuentas.bloquearDelTitularDe(numeroCuenta)
                .flatMap(delCliente -> {
                    if (delCliente.isEmpty()) {
                        return Mono.error(new NegocioException(CodigoEnum.CUENTA_NO_EXISTE, "La cuenta no existe"));
                    }
                    // Se busca después del bloqueo: un reintento simultáneo espera y encuentra el original.
                    return movimientos.buscarAbono(idAbono)
                            .flatMap(original -> repetir(original, numeroCuenta, valor))
                            .switchIfEmpty(Mono.defer(() -> aplicar(numeroCuenta, idAbono, valor, delCliente)));
                })
                .as(transaccion::transactional)
                // Mismo idAbono a la vez en cuentas de clientes distintos: el segundo intento ve el original.
                .retryWhen(Retry.max(1).filter(DuplicateKeyException.class::isInstance));
    }

    private Mono<AbonoRecord> repetir(AbonoRecord original, String numeroCuenta, long valor) {
        return original.cuenta().equals(numeroCuenta) && original.valor() == valor
                ? Mono.just(original)
                : Mono.error(new NegocioException(CodigoEnum.ABONO_EN_CONFLICTO,
                        "El idAbono ya se usó con otra cuenta u otro valor"));
    }

    private Mono<AbonoRecord> aplicar(String numeroCuenta, String idAbono, long valor, List<CuentaRecord> antes) {
        List<CuentaRecord> conAbono = antes.stream()
                .map(c -> c.numero().equals(numeroCuenta)
                        ? new CuentaRecord(c.numero(), c.documento(), c.tipo(), c.saldoDisponible() + valor) : c)
                .toList();
        long saldoConAbono = conAbono.stream().filter(c -> c.numero().equals(numeroCuenta))
                .mapToLong(CuentaRecord::saldoDisponible).sum();
        return ordenes.vigentesDe(antes.getFirst().documento()).flatMap((List<OrdenRecord> vigentes) -> {
            List<RetencionRecord> retenciones = reglamento.alRecibirAbono(numeroCuenta, valor, conAbono, vigentes);
            long retenido = retenciones.stream().mapToLong(RetencionRecord::valor).sum();
            AbonoRecord abono = new AbonoRecord(idAbono, numeroCuenta, valor, retenido, saldoConAbono - retenido);
            return movimientos.crearAbono(abono)
                    .then(cuentas.sumarAlSaldo(numeroCuenta, valor - retenido))
                    .thenMany(Flux.fromIterable(retenciones).concatMap(r -> movimientos.crearRetencion(r)
                            .then(ordenes.sumarRetenido(r.oficio(), r.valor()))))
                    .then(Mono.just(abono));
        });
    }
}
