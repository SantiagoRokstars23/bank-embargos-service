package co.banconevado.embargos.cdj;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static org.assertj.core.api.Assertions.assertThat;

import co.banconevado.embargos.BaseIntegracion;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Cada Consignador nuevo equivale a reiniciar la réplica. */
@ExtendWith(OutputCaptureExtension.class)
class CredencialCdjTest extends BaseIntegracion {

    /** Fragmento sin tildes: la consola de Windows puede alterarlas. */
    private static final String ALERTA = "corrija CDJ_API_KEY y reinicie";
    private static int serie;

    @Autowired
    ConsignacionRepositorio repositorio;
    @Autowired
    ClienteCdj cliente;
    @Autowired
    CdjPropiedadesRecord propiedades;

    private String cuenta;
    private String documento;

    @BeforeEach
    void docePendientes() {
        CDJ.resetAll();
        ejecutar("UPDATE movimiento SET estado_deposito = 'CONSTITUIDO' WHERE estado_deposito = 'PENDIENTE'");
        serie++;
        cuenta = "7701-" + (2000 + serie);
        documento = "CC " + (770_000_000 + serie);
        crearCuenta(cuenta, documento, "CORRIENTE", 0);
        orden("CRED-" + serie, documento, "EJECUTIVA", 1_000).expectStatus().isCreated();
        for (int i = 0; i < 12; i++) {
            abono("CRED-" + serie + "-" + i, cuenta, 10).expectStatus().isOk();
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {401, 403})
    @DisplayName("Credencial rechazada: alerta inmediata, sin reintentos y con recuperación al reiniciar")
    void credencialRechazada(int estado, CapturedOutput registro) {
        CDJ.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(estado)));
        Consignador consignador = nuevo(0);
        consignador.procesarSiguiente().block();
        assertThat(registro.getAll()).containsOnlyOnce(ALERTA)
                .doesNotContain("clave-de-prueba", cuenta, documento.substring(3));

        adelantarReloj();
        assertThat(consignador.procesarSiguiente().block()).isFalse();
        CDJ.verify(1, anyRequestedFor(anyUrl()));
        assertThat(pendientes()).isEqualTo(12);

        CDJ.resetAll();
        CDJ.stubFor(get(anyUrl()).willReturn(okJson("[]")));
        CDJ.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json").withBody("{\"numeroDeposito\":\"1\"}")));
        Consignador reiniciado = nuevo(0);
        while (reiniciado.procesarSiguiente().block()) {
            // vacía la cola
        }
        assertThat(pendientes()).isZero();
        assertThat(CDJ.findAll(postRequestedFor(anyUrl())).stream()
                .map(s -> s.getBodyAsString().replaceAll(".*\"referencia\":\"([^\"]+)\".*", "$1")))
                .hasSize(12).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("Credencial rechazada en la consulta: también suspende")
    void rechazadaAlConsultar(CapturedOutput registro) {
        ejecutar("UPDATE movimiento SET ultimo_envio_en = now() - interval '1 hour' WHERE cuenta = '" + cuenta + "'");
        CDJ.stubFor(get(anyUrl()).willReturn(aResponse().withStatus(401)));
        Consignador consignador = nuevo(0);
        consignador.procesarSiguiente().block();
        assertThat(consignador.procesarSiguiente().block()).isFalse();
        assertThat(registro.getAll()).containsOnlyOnce(ALERTA);
        CDJ.verify(0, postRequestedFor(anyUrl()));
        assertThat(pendientes()).isEqualTo(12);
    }

    @Test
    @DisplayName("Los 8 trabajadores se detienen: como máximo un envío cada uno y una sola alerta")
    void trabajadoresDetenidos(CapturedOutput registro) throws Exception {
        CDJ.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(401).withFixedDelay(200)));
        Consignador consignador = nuevo(8);
        consignador.iniciar();
        try {
            Thread.sleep(1_500);
            int enviados = CDJ.findAll(anyRequestedFor(anyUrl())).size();
            assertThat(enviados).isBetween(1, 8);
            adelantarReloj();
            Thread.sleep(2_500);
            CDJ.verify(enviados, anyRequestedFor(anyUrl()));
            assertThat(registro.getAll()).containsOnlyOnce(ALERTA);
            assertThat(pendientes()).isEqualTo(12);
        } finally {
            consignador.detener();
        }
    }

    private Consignador nuevo(int trabajadores) {
        return new Consignador(repositorio, cliente, new CdjPropiedadesRecord(propiedades.url(), propiedades.apiKey(),
                Duration.ofSeconds(1), trabajadores));
    }

    private long pendientes() {
        return numero("SELECT count(*) FROM movimiento WHERE estado_deposito = 'PENDIENTE' AND cuenta = '" + cuenta + "'");
    }

    private void adelantarReloj() {
        ejecutar("""
                UPDATE movimiento SET proximo_intento_en = proximo_intento_en - interval '2 hours',
                       ultimo_envio_en = ultimo_envio_en - interval '2 hours' WHERE cuenta = '%s'""".formatted(cuenta));
    }

    private void ejecutar(String sql) {
        db.sql(sql).then().block();
    }
}
