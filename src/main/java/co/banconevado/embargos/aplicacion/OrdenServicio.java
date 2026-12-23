package co.banconevado.embargos.aplicacion;

import co.banconevado.embargos.aplicacion.NegocioException.CodigoEnum;
import co.banconevado.embargos.dominio.CuentaRecord;
import co.banconevado.embargos.dominio.OrdenRecord;
import co.banconevado.embargos.dominio.ReglamentoEmbargos;
import co.banconevado.embargos.dominio.RetencionRecord;
import co.banconevado.embargos.dominio.TipoOrdenEnum;
import co.banconevado.embargos.persistencia.CuentaRepositorio;
import co.banconevado.embargos.persistencia.MovimientoRepositorio;
import co.banconevado.embargos.persistencia.MovimientoRepositorio.RetencionConsignableRecord;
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

    public record OrdenDetalladaRecord(OrdenRecord orden, List<RetencionConsignableRecord> retenciones) {
    }

    public record RegistroRecord(OrdenDetalladaRecord detalle, boolean nueva) {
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

    public Mono<RegistroRecord> registrar(String oficio, String documento, TipoOrdenEnum tipo, long valor) {
        OrdenRecord solicitada = OrdenRecord.nueva(oficio, documento, tipo, valor);
        return cuentas.bloquearPorDocumento(documento)
                .flatMap(delCliente -> ordenes.buscar(oficio)
                        .flatMap(existente -> repetir(existente, solicitada))
                        .switchIfEmpty(Mono.defer(() -> crear(solicitada, delCliente))))
                .as(transaccion::transactional)
                .retryWhen(Retry.max(1).filter(DuplicateKeyException.class::isInstance));
    }

    public Mono<OrdenDetalladaRecord> consultar(String oficio) {
        return ordenes.buscar(oficio)
                .switchIfEmpty(Mono.error(() -> new NegocioException(CodigoEnum.ORDEN_NO_EXISTE, "La orden no existe")))
                .flatMap(this::detallar);
    }

    private Mono<RegistroRecord> repetir(OrdenRecord existente, OrdenRecord solicitada) {
        boolean igual = existente.documento().equals(solicitada.documento())
                && existente.tipo() == solicitada.tipo() && existente.valor() == solicitada.valor();
        return igual ? detallar(existente).map(detalle -> new RegistroRecord(detalle, false))
                : Mono.error(new NegocioException(CodigoEnum.OFICIO_EN_CONFLICTO,
                        "El oficio ya está registrado con otros datos"));
    }

    private Mono<RegistroRecord> crear(OrdenRecord orden, List<CuentaRecord> delCliente) {
        if (delCliente.isEmpty()) {
            return Mono.error(new NegocioException(CodigoEnum.CLIENTE_NO_EXISTE, "El documento no es de un cliente"));
        }
        List<RetencionRecord> retenciones = reglamento.alRegistrarOrden(orden, delCliente);
        long retenido = retenciones.stream().mapToLong(RetencionRecord::valor).sum();
        return ordenes.crear(orden.retener(retenido))
                .thenMany(Flux.fromIterable(retenciones).concatMap(r -> movimientos.crearRetencion(r)
                        .then(cuentas.sumarAlSaldo(r.cuenta(), -r.valor()))))
                .then(Mono.defer(() -> consultar(orden.oficio())))
                .map(detalle -> new RegistroRecord(detalle, true));
    }

    private Mono<OrdenDetalladaRecord> detallar(OrdenRecord orden) {
        return movimientos.retencionesDe(orden.oficio()).map(lista -> new OrdenDetalladaRecord(orden, lista));
    }
}
