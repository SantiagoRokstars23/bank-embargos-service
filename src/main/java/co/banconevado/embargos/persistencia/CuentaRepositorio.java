package co.banconevado.embargos.persistencia;

import co.banconevado.embargos.dominio.CuentaRecord;
import co.banconevado.embargos.dominio.TipoCuentaEnum;
import io.r2dbc.spi.Readable;
import java.util.List;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

/**
 * Bloquea siempre TODAS las cuentas del cliente y en el mismo orden: el monto inembargable depende
 * de la suma de sus ahorros, y el orden fijo evita interbloqueos.
 */
@Repository
public class CuentaRepositorio {

    private final DatabaseClient db;

    public CuentaRepositorio(DatabaseClient db) {
        this.db = db;
    }

    public Mono<List<CuentaRecord>> bloquearPorDocumento(String documento) {
        return db.sql("SELECT * FROM cuenta WHERE documento = :documento ORDER BY numero FOR UPDATE")
                .bind("documento", documento).map(CuentaRepositorio::leer).all().collectList();
    }

    /** Lista vacía si la cuenta no existe. */
    public Mono<List<CuentaRecord>> bloquearDelTitularDe(String numero) {
        return db.sql("""
                        SELECT * FROM cuenta WHERE documento = (SELECT documento FROM cuenta WHERE numero = :numero)
                        ORDER BY numero FOR UPDATE""")
                .bind("numero", numero).map(CuentaRepositorio::leer).all().collectList();
    }

    public Mono<Void> sumarAlSaldo(String numero, long diferencia) {
        return db.sql("UPDATE cuenta SET saldo_disponible = saldo_disponible + :diferencia WHERE numero = :numero")
                .bind("diferencia", diferencia).bind("numero", numero).then();
    }

    private static CuentaRecord leer(Readable fila) {
        return new CuentaRecord(fila.get("numero", String.class), fila.get("documento", String.class),
                TipoCuentaEnum.valueOf(fila.get("tipo", String.class)), fila.get("saldo_disponible", Long.class));
    }
}
