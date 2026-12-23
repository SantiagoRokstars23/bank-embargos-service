package co.banconevado.embargos;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Servicio completo contra un PostgreSQL desechable: los bloqueos solo se prueban con la base real. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "embargos.cdj.api-key=clave-de-prueba", "embargos.cdj.tiempo-maximo=1s", "embargos.cdj.trabajadores=0"})
@Import(BaseIntegracion.Contenedores.class)
public abstract class BaseIntegracion {

    @TestConfiguration(proxyBeanMethods = false)
    static class Contenedores {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:16-alpine");
        }
    }

    protected static final WireMockServer CDJ = new WireMockServer(options().dynamicPort());

    @DynamicPropertySource
    static void cdj(DynamicPropertyRegistry registro) {
        CDJ.start();
        registro.add("embargos.cdj.url", CDJ::baseUrl);
    }

    @LocalServerPort
    int puerto;
    @Autowired
    protected DatabaseClient db;
    protected WebTestClient http;

    @BeforeEach
    void cliente() {
        http = WebTestClient.bindToServer().baseUrl("http://localhost:" + puerto).build();
    }

    protected WebTestClient.ResponseSpec orden(String oficio, String documento, String tipo, long valor) {
        return publicar("EMBARGOS", "/ordenes", """
                {"oficio":"%s","documento":"%s","tipo":"%s","valor":%d}""".formatted(oficio, documento, tipo, valor));
    }

    protected WebTestClient.ResponseSpec abono(String id, String cuenta, long valor) {
        return publicar("NUCLEO", "/cuentas/" + cuenta + "/abonos", """
                {"idAbono":"%s","valor":%d}""".formatted(id, valor));
    }

    protected WebTestClient.ResponseSpec publicar(String consumidor, String ruta, String json) {
        return http.post().uri(ruta).header("X-Consumidor", consumidor)
                .header("Content-Type", "application/json").bodyValue(json).exchange();
    }

    protected long numero(String sql) {
        return db.sql(sql).map(f -> f.get(0, Long.class)).one().block();
    }

    protected void crearCuenta(String numero, String documento, String tipo, long saldo) {
        db.sql("INSERT INTO cuenta VALUES ($1, 'PRUEBA', $2, $3, $4)")
                .bind(0, numero).bind(1, documento).bind(2, tipo).bind(3, saldo).then().block();
    }
}
