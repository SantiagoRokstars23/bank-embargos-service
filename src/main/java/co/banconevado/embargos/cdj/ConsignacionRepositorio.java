package co.banconevado.embargos.cdj;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

/** Usa la hora de PostgreSQL, así las réplicas no dependen de sus propios relojes. */
@Repository
class ConsignacionRepositorio {

    /** Una retención reservada. El número de intento identifica la reserva. */
    record PendienteRecord(long id, UUID referencia, String oficio, String documento, String cuenta, long valor,
                     int intento, OffsetDateTime ultimoEnvio, long segundosDesdeEnvio, long horasPendiente) {
    }

    private final DatabaseClient db;

    ConsignacionRepositorio(DatabaseClient db) {
        this.db = db;
    }

    /** SKIP LOCKED: dos trabajadores o réplicas nunca reservan la misma retención. */
    Mono<PendienteRecord> reservar(Duration plazo) {
        return db.sql("""
                        UPDATE movimiento m
                        SET intentos = m.intentos + 1, proximo_intento_en = now() + make_interval(secs => :plazo)
                        FROM orden o
                        WHERE o.oficio = m.oficio AND m.id = (
                            SELECT id FROM movimiento
                            WHERE estado_deposito = 'PENDIENTE' AND proximo_intento_en <= now()
                            ORDER BY proximo_intento_en LIMIT 1 FOR UPDATE SKIP LOCKED)
                        RETURNING m.id, m.referencia, m.oficio, o.documento, m.cuenta, m.valor, m.intentos,
                            m.ultimo_envio_en,
                            coalesce(extract(epoch FROM now() - m.ultimo_envio_en), 0)::bigint AS desde_envio,
                            (extract(epoch FROM now() - m.creado_en) / 3600)::bigint AS horas""")
                .bind("plazo", (double) plazo.toSeconds())
                .map(f -> new PendienteRecord(f.get("id", Long.class), f.get("referencia", UUID.class),
                        f.get("oficio", String.class), f.get("documento", String.class), f.get("cuenta", String.class),
                        f.get("valor", Long.class), f.get("intentos", Integer.class),
                        f.get("ultimo_envio_en", OffsetDateTime.class), f.get("desde_envio", Long.class),
                        f.get("horas", Long.class)))
                .one();
    }

    /** Se confirma ANTES de llamar a la CDJ. Falso si la reserva venció y ya la tiene otro. */
    Mono<Boolean> marcarEnvio(PendienteRecord p) {
        return db.sql("""
                        UPDATE movimiento SET ultimo_envio_en = now()
                        WHERE id = :id AND intentos = :intento AND estado_deposito = 'PENDIENTE'
                          AND proximo_intento_en > now()""")
                .bind("id", p.id()).bind("intento", p.intento()).fetch().rowsUpdated().map(filas -> filas == 1);
    }

    /** No exige la reserva: un depósito confirmado es un hecho, aunque la respuesta llegue tarde. */
    Mono<Void> constituido(PendienteRecord p, String numeroDeposito) {
        return db.sql("""
                        UPDATE movimiento SET estado_deposito = 'CONSTITUIDO', numero_deposito = :numero
                        WHERE id = :id AND estado_deposito = 'PENDIENTE'""")
                .bind("numero", numeroDeposito).bind("id", p.id()).then();
    }

    Mono<Void> rechazado(PendienteRecord p, String motivo) {
        return db.sql("""
                        UPDATE movimiento SET estado_deposito = 'RECHAZADO', motivo_rechazo = :motivo
                        WHERE id = :id AND intentos = :intento AND estado_deposito = 'PENDIENTE'""")
                .bind("motivo", motivo).bind("id", p.id()).bind("intento", p.intento()).then();
    }

    Mono<Void> reprogramar(PendienteRecord p, Duration espera) {
        return db.sql("""
                        UPDATE movimiento SET proximo_intento_en = now() + make_interval(secs => :espera)
                        WHERE id = :id AND intentos = :intento""")
                .bind("espera", (double) espera.toSeconds()).bind("id", p.id()).bind("intento", p.intento()).then();
    }

    /** Un 503 no constituyó nada: se restaura el envío anterior, que sí pudo quedar incierto. */
    Mono<Void> deshacerEnvio(PendienteRecord p) {
        var sql = db.sql("UPDATE movimiento SET ultimo_envio_en = :anterior WHERE id = :id AND intentos = :intento")
                .bind("id", p.id()).bind("intento", p.intento());
        return (p.ultimoEnvio() == null ? sql.bindNull("anterior", OffsetDateTime.class)
                : sql.bind("anterior", p.ultimoEnvio())).then();
    }
}
