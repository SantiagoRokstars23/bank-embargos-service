package co.banconevado.embargos.persistencia;

import co.banconevado.embargos.dominio.EstadoDepositoEnum;
import co.banconevado.embargos.dominio.RetencionRecord;
import java.util.List;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public class MovimientoRepositorio {

    public record AbonoRecord(String idAbono, String cuenta, long valor, long valorRetenido, long saldoDisponible) {
    }

    public record RetencionConsignableRecord(String cuenta, long valor, EstadoDepositoEnum estadoDeposito) {
    }

    private final DatabaseClient db;

    public MovimientoRepositorio(DatabaseClient db) {
        this.db = db;
    }

    public Mono<AbonoRecord> buscarAbono(String idAbono) {
        return db.sql("SELECT * FROM movimiento WHERE tipo = 'ABONO' AND id_abono = :idAbono")
                .bind("idAbono", idAbono)
                .map(f -> new AbonoRecord(f.get("id_abono", String.class), f.get("cuenta", String.class),
                        f.get("valor", Long.class), f.get("valor_retenido", Long.class),
                        f.get("saldo_resultante", Long.class)))
                .one();
    }

    public Mono<Void> crearAbono(AbonoRecord abono) {
        return db.sql("""
                        INSERT INTO movimiento (tipo, cuenta, valor, id_abono, valor_retenido, saldo_resultante)
                        VALUES ('ABONO', :cuenta, :valor, :idAbono, :retenido, :saldo)""")
                .bind("cuenta", abono.cuenta()).bind("valor", abono.valor()).bind("idAbono", abono.idAbono())
                .bind("retenido", abono.valorRetenido()).bind("saldo", abono.saldoDisponible()).then();
    }

    /** La referencia nace con la retención y no cambia nunca: los reintentos a la CDJ la reutilizan. */
    public Mono<Void> crearRetencion(RetencionRecord retencion) {
        return db.sql("""
                        INSERT INTO movimiento (tipo, cuenta, valor, oficio, referencia, estado_deposito)
                        VALUES ('RETENCION', :cuenta, :valor, :oficio, :referencia, 'PENDIENTE')""")
                .bind("cuenta", retencion.cuenta()).bind("valor", retencion.valor())
                .bind("oficio", retencion.oficio()).bind("referencia", UUID.randomUUID()).then();
    }

    public Mono<List<RetencionConsignableRecord>> retencionesDe(String oficio) {
        return db.sql("""
                        SELECT cuenta, valor, estado_deposito FROM movimiento
                        WHERE tipo = 'RETENCION' AND oficio = :oficio ORDER BY id""")
                .bind("oficio", oficio)
                .map(f -> new RetencionConsignableRecord(f.get("cuenta", String.class), f.get("valor", Long.class),
                        EstadoDepositoEnum.valueOf(f.get("estado_deposito", String.class))))
                .all().collectList();
    }
}
