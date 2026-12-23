package co.banconevado.embargos;

import static org.assertj.core.api.Assertions.assertThat;

import co.banconevado.embargos.persistencia.ErroresTransitorios;
import io.r2dbc.spi.Connection;
import io.r2dbc.spi.ConnectionFactories;
import io.r2dbc.spi.ConnectionFactory;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.r2dbc.core.DatabaseClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Con los límites reales de application.yml. */
class SaturacionTest extends BaseIntegracion {

    @Autowired
    ConnectionFactory conexiones;

    @Test
    @DisplayName("Cuenta bloqueada: 503 antes de los 5 s del Núcleo, y repetir el idAbono lo aplica una sola vez")
    void cuentaBloqueada() {
        crearCuenta("SAT-0001", "CC 66000001", "CORRIENTE", 0);
        Connection otra = abrir();
        Mono.from(otra.beginTransaction()).block();
        Flux.from(otra.createStatement("SELECT 1 FROM cuenta WHERE numero = 'SAT-0001' FOR UPDATE").execute())
                .flatMap(r -> r.map(f -> 1)).blockLast();
        try {
            esperarOcupado("SAT-A", "SAT-0001");
        } finally {
            Mono.from(otra.rollbackTransaction()).block();
            cerrar(otra);
        }
        repetirSinDuplicar("SAT-A", "SAT-0001");
    }

    @Test
    @DisplayName("Pool agotado: 503, y repetir el idAbono lo aplica una sola vez")
    void poolAgotado() {
        crearCuenta("SAT-0002", "CC 66000002", "CORRIENTE", 0);
        List<Connection> todas = IntStream.range(0, 20).mapToObj(i -> abrir()).toList();
        try {
            esperarOcupado("SAT-B", "SAT-0002");
        } finally {
            todas.forEach(SaturacionTest::cerrar);
        }
        repetirSinDuplicar("SAT-B", "SAT-0002");
    }

    @Test
    @DisplayName("Un error inesperado de la base sigue siendo 500")
    void errorInesperado() {
        crearCuenta("SAT-0003", "CC 66000003", "CORRIENTE", Long.MAX_VALUE - 5);
        abono("SAT-C", "SAT-0003", 1_000).expectStatus().isEqualTo(500).expectBody()
                .jsonPath("$.codigo").isEqualTo("ERROR_INTERNO");
        assertThat(numero("SELECT count(*) FROM movimiento WHERE id_abono = 'SAT-C'")).isZero();
    }

    @Test
    @DisplayName("Clasificación con errores reales de PostgreSQL")
    void clasificacion() {
        assertThat(ErroresTransitorios.es(errorDe(db, "SELECT pg_sleep(4)"))).as("consulta vencida").isTrue();
        DatabaseClient sinServidor = DatabaseClient.create(
                ConnectionFactories.get("r2dbc:postgresql://u:p@localhost:1/x"));
        assertThat(ErroresTransitorios.es(errorDe(sinServidor, "SELECT 1"))).as("sin conexión").isTrue();

        assertThat(ErroresTransitorios.es(errorDe(db, "SELECT * FROM no_existe"))).as("SQL inválido").isFalse();
        assertThat(ErroresTransitorios.es(errorDe(db, "INSERT INTO cuenta VALUES ('Z', 'Z', 'Z', 'OTRO', 0)")))
                .as("restricción").isFalse();
        assertThat(ErroresTransitorios.es(new IllegalStateException())).as("ajeno a la base").isFalse();
    }

    private void esperarOcupado(String idAbono, String cuenta) {
        long inicio = System.nanoTime();
        abono(idAbono, cuenta, 10).expectStatus().isEqualTo(503).expectBody()
                .jsonPath("$.codigo").isEqualTo("REINTENTAR");
        assertThat((System.nanoTime() - inicio) / 1_000_000).isLessThan(5_000);
    }

    private void repetirSinDuplicar(String idAbono, String cuenta) {
        for (int vez = 0; vez < 3; vez++) {
            abono(idAbono, cuenta, 10).expectStatus().isOk().expectBody()
                    .jsonPath("$.saldoDisponible").isEqualTo(10);
        }
        assertThat(numero("SELECT count(*) FROM movimiento WHERE id_abono = '" + idAbono + "'")).isEqualTo(1);
        assertThat(numero("SELECT saldo_disponible FROM cuenta WHERE numero = '" + cuenta + "'")).isEqualTo(10);
    }

    private static Throwable errorDe(DatabaseClient cliente, String sql) {
        return cliente.sql(sql).then().materialize().block().getThrowable();
    }

    private Connection abrir() {
        return Mono.from(conexiones.create()).block();
    }

    private static void cerrar(Connection conexion) {
        Mono.from(conexion.close()).block();
    }
}
