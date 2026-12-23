package co.banconevado.embargos.persistencia;

import co.banconevado.embargos.dominio.EstadoOrdenEnum;
import co.banconevado.embargos.dominio.OrdenRecord;
import co.banconevado.embargos.dominio.TipoOrdenEnum;
import io.r2dbc.spi.Readable;
import java.util.List;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public class OrdenRepositorio {

    private final DatabaseClient db;

    public OrdenRepositorio(DatabaseClient db) {
        this.db = db;
    }

    public Mono<OrdenRecord> buscar(String oficio) {
        return db.sql("SELECT * FROM orden WHERE oficio = :oficio").bind("oficio", oficio)
                .map(OrdenRepositorio::leer).one();
    }

    public Mono<List<OrdenRecord>> vigentesDe(String documento) {
        return db.sql("SELECT * FROM orden WHERE documento = :documento AND estado = 'VIGENTE'")
                .bind("documento", documento).map(OrdenRepositorio::leer).all().collectList();
    }

    public Mono<Void> crear(OrdenRecord orden) {
        return db.sql("""
                        INSERT INTO orden (oficio, documento, tipo, valor, retenido, estado)
                        VALUES (:oficio, :documento, :tipo, :valor, :retenido, :estado)""")
                .bind("oficio", orden.oficio()).bind("documento", orden.documento())
                .bind("tipo", orden.tipo().name()).bind("valor", orden.valor())
                .bind("retenido", orden.retenido()).bind("estado", orden.estado().name()).then();
    }

    public Mono<Void> sumarRetenido(String oficio, long valor) {
        return db.sql("""
                        UPDATE orden SET retenido = retenido + :valor,
                               estado = CASE WHEN retenido + :valor = valor THEN 'CUMPLIDA' ELSE estado END
                        WHERE oficio = :oficio""")
                .bind("valor", valor).bind("oficio", oficio).then();
    }

    private static OrdenRecord leer(Readable fila) {
        return new OrdenRecord(fila.get("secuencia", Long.class), fila.get("oficio", String.class),
                fila.get("documento", String.class), TipoOrdenEnum.valueOf(fila.get("tipo", String.class)),
                fila.get("valor", Long.class), fila.get("retenido", Long.class),
                EstadoOrdenEnum.valueOf(fila.get("estado", String.class)));
    }
}
