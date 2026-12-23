package co.banconevado.embargos;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Servicio completo contra un PostgreSQL desechable: los bloqueos solo se prueban con la base real. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "embargos.cdj.api-key=clave-de-prueba", "embargos.cdj.tiempo-maximo=1s", "embargos.cdj.trabajadores=0"})
public abstract class BaseIntegracion {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    protected static final WireMockServer CDJ = new WireMockServer(options().dynamicPort());

    @DynamicPropertySource
    static void dependencias(DynamicPropertyRegistry registro) {
        // Solo se cambia la dirección. Con @ServiceConnection se perderían los límites de espera de application.yml.
        POSTGRES.start();
        registro.add("spring.r2dbc.url", () -> POSTGRES.getJdbcUrl().replace("jdbc:", "r2dbc:"));
        registro.add("spring.r2dbc.username", POSTGRES::getUsername);
        registro.add("spring.r2dbc.password", POSTGRES::getPassword);
        registro.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registro.add("spring.flyway.user", POSTGRES::getUsername);
        registro.add("spring.flyway.password", POSTGRES::getPassword);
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
