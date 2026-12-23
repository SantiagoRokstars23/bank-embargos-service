package co.banconevado.embargos.aplicacion;

import co.banconevado.embargos.aplicacion.NegocioException.Codigo;
import co.banconevado.embargos.dominio.Cuenta;
import co.banconevado.embargos.dominio.Orden;
import co.banconevado.embargos.dominio.ReglamentoEmbargos;
import co.banconevado.embargos.dominio.Retencion;
import co.banconevado.embargos.dominio.TipoOrden;
import co.banconevado.embargos.persistencia.CuentaRepositorio;
import co.banconevado.embargos.persistencia.MovimientoRepositorio;
import co.banconevado.embargos.persistencia.MovimientoRepositorio.RetencionConsignable;
import co.banconevado.embargos.persistencia.OrdenRepositorio;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

@Service
public class OrdenServicio {

    public record OrdenDetallada(Orden orden, List<RetencionConsignable> retenciones) {
    }

    public record Registro(OrdenDetallada detalle, boolean nueva) {
    }

    private final CuentaRepositorio cuentas;
    private final OrdenRepositorio ordenes;
    private final MovimientoRepositorio movimientos;
    private final ReglamentoEmbargos reglamento;
    private final TransactionalOperator transaccion;

    public OrdenServicio(CuentaRepositorio cuentas, OrdenRepositorio ordenes, MovimientoRepositorio movimientos,
                         ReglamentoEmbargos reglamento, TransactionalOperator transaccion) {
        this.cuentas = cuentas;
        this.ordenes = ordenes;
        this.movimientos = movimientos;
        this.reglamento = reglamento;
        this.transaccion = transaccion;
    }

    public Mono<Registro> registrar(String oficio, String documento, TipoOrden tipo, long valor) {
        Orden solicitada = new Orden(0, oficio, documento, tipo, valor, 0);
        return cuentas.bloquearPorDocumento(documento)
                .flatMap(delCliente -> ordenes.buscar(oficio)
                        .flatMap(existente -> repetir(existente, solicitada))
                        .switchIfEmpty(Mono.defer(() -> crear(solicitada, delCliente))))
                .as(transaccion::transactional)
                .retryWhen(Retry.max(1).filter(DuplicateKeyException.class::isInstance));
    }

    public Mono<OrdenDetallada> consultar(String oficio) {
        return ordenes.buscar(oficio)
                .switchIfEmpty(Mono.error(() -> new NegocioException(Codigo.ORDEN_NO_EXISTE, "La orden no existe")))
                .flatMap(this::detallar);
    }

    private Mono<Registro> repetir(Orden existente, Orden solicitada) {
        boolean igual = existente.documento().equals(solicitada.documento())
                && existente.tipo() == solicitada.tipo() && existente.valor() == solicitada.valor();
        return igual ? detallar(existente).map(detalle -> new Registro(detalle, false))
                : Mono.error(new NegocioException(Codigo.OFICIO_EN_CONFLICTO,
                        "El oficio ya está registrado con otros datos"));
    }

    private Mono<Registro> crear(Orden orden, List<Cuenta> delCliente) {
        if (delCliente.isEmpty()) {
            return Mono.error(new NegocioException(Codigo.CLIENTE_NO_EXISTE, "El documento no es de un cliente"));
        }
        List<Retencion> retenciones = reglamento.alRegistrarOrden(orden, delCliente);
        long retenido = retenciones.stream().mapToLong(Retencion::valor).sum();
        return ordenes.crear(new Orden(0, orden.oficio(), orden.documento(), orden.tipo(), orden.valor(), retenido))
                .thenMany(Flux.fromIterable(retenciones).concatMap(r -> movimientos.crearRetencion(r)
                        .then(cuentas.sumarAlSaldo(r.cuenta(), -r.valor()))))
                .then(Mono.defer(() -> consultar(orden.oficio())))
                .map(detalle -> new Registro(detalle, true));
    }

    private Mono<OrdenDetallada> detallar(Orden orden) {
        return movimientos.retencionesDe(orden.oficio()).map(lista -> new OrdenDetallada(orden, lista));
    }
}
