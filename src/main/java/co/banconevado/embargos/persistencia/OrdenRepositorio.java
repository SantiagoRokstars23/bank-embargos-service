package co.banconevado.embargos.persistencia;

import co.banconevado.embargos.dominio.EstadoOrden;
import co.banconevado.embargos.dominio.Orden;
import co.banconevado.embargos.dominio.TipoOrden;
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

    public Mono<Orden> buscar(String oficio) {
        return db.sql("SELECT * FROM orden WHERE oficio = :oficio").bind("oficio", oficio)
                .map(OrdenRepositorio::leer).one();
    }

    public Mono<List<Orden>> vigentesDe(String documento) {
        return db.sql("SELECT * FROM orden WHERE documento = :documento AND estado = 'VIGENTE'")
                .bind("documento", documento).map(OrdenRepositorio::leer).all().collectList();
    }

    public Mono<Void> crear(Orden orden) {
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

    private static Orden leer(Readable fila) {
        return new Orden(fila.get("secuencia", Long.class), fila.get("oficio", String.class),
                fila.get("documento", String.class), TipoOrden.valueOf(fila.get("tipo", String.class)),
                fila.get("valor", Long.class), fila.get("retenido", Long.class),
                EstadoOrden.valueOf(fila.get("estado", String.class)));
    }
}
