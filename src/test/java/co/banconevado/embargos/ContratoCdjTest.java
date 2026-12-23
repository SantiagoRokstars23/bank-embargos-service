package co.banconevado.embargos;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import co.banconevado.embargos.cdj.Consignador;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import reactor.core.publisher.Flux;

@ExtendWith(OutputCaptureExtension.class)
class ContratoCdjTest extends BaseIntegracion {

    private static final AtomicInteger SERIE = new AtomicInteger();
    private static final String CREADO = """
            {"referencia":"R","numeroDeposito":"4500098123","valor":700}""";

    @Autowired
    Consignador consignador;

    private String oficio;
    private String documento;
    private String cuenta;

    @BeforeEach
    void unaRetencionPendiente() {
        CDJ.resetAll();
        // Las retenciones de otras pruebas no deben entrar en la cola de esta.
        ejecutar("UPDATE movimiento SET estado_deposito = 'CONSTITUIDO' WHERE estado_deposito = 'PENDIENTE'");
        int n = SERIE.incrementAndGet();
        oficio = "CDJ-" + n;
        documento = "CC " + (880_000_000 + n);
        cuenta = "8801-" + (1000 + n);
        crearCuenta(cuenta, documento, "CORRIENTE", 700);
        orden(oficio, documento, "EJECUTIVA", 1_000_000).expectStatus().isCreated();
    }

    @Test
    @DisplayName("201: queda CONSTITUIDO y la solicitud cumple el contrato")
    void constituido() {
        responder(aResponse().withStatus(201).withHeader("Content-Type", "application/json").withBody(CREADO));
        assertThat(procesar()).isTrue();
        esperarEstado("CONSTITUIDO");
        CDJ.verify(1, postRequestedFor(urlPathEqualTo("/v1/depositos"))
                .withHeader("X-Api-Key", equalTo("clave-de-prueba"))
                .withRequestBody(equalToJson("""
                        {"referencia":"%s","oficio":"%s","documento":"%s","valor":700}"""
                        .formatted(referencia(), oficio, documento), true, false)));
        assertThat(procesar()).isFalse();
    }

    @Test
    @DisplayName("422: queda RECHAZADO y no se reintenta")
    void rechazado() {
        responder(aResponse().withStatus(422).withHeader("Content-Type", "application/json")
                .withBody("{\"motivo\":\"documento inválido\"}"));
        procesar();
        esperarEstado("RECHAZADO");
        adelantarReloj();
        assertThat(procesar()).isFalse();
    }

    @Test
    @DisplayName("503: sigue PENDIENTE y se reenvía con la misma referencia")
    void noDisponible() {
        responder(aResponse().withStatus(503));
        procesar();
        esperarEstado("PENDIENTE");
        assertThat(procesar()).as("respeta la espera").isFalse();

        responder(aResponse().withStatus(201).withHeader("Content-Type", "application/json").withBody(CREADO));
        adelantarReloj();
        procesar();
        esperarEstado("CONSTITUIDO");
        assertThat(referenciasEnviadas()).hasSize(2).containsOnly(referencia());
    }

    @Test
    @DisplayName("Respuesta que no llega a tiempo, pero el depósito existe: se confirma sin reenviar")
    void tardiaYConstituida() {
        responder(aResponse().withStatus(201).withBody(CREADO).withFixedDelay(1_500));
        procesar();
        esperarEstado("PENDIENTE");

        consultaDevuelve("[" + CREADO + "]");
        adelantarReloj();
        procesar();
        esperarEstado("CONSTITUIDO");
        assertThat(referenciasEnviadas()).hasSize(1);
    }

    @Test
    @DisplayName("Conexión cortada y sin depósito: solo se reenvía pasado el plazo de aparición")
    void cortadaYNoConstituida() {
        responder(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));
        procesar();
        consultaDevuelve("[]");
        ejecutar("UPDATE movimiento SET proximo_intento_en = now() WHERE oficio = '" + oficio + "'");
        procesar();
        assertThat(referenciasEnviadas()).as("consulta vacía antes de 60 s no prueba nada").hasSize(1);

        responder(aResponse().withStatus(201).withHeader("Content-Type", "application/json").withBody(CREADO));
        adelantarReloj();
        procesar();
        esperarEstado("CONSTITUIDO");
        assertThat(referenciasEnviadas()).hasSize(2).containsOnly(referencia());
    }

    @Test
    @DisplayName("Envío incierto y consulta con 503 (mantenimiento): no se reenvía a ciegas")
    void consultaNoDisponible() {
        responder(aResponse().withFault(Fault.EMPTY_RESPONSE));
        procesar();
        CDJ.stubFor(get(urlPathEqualTo("/v1/depositos")).willReturn(aResponse().withStatus(503)));
        adelantarReloj();
        procesar();
        esperarEstado("PENDIENTE");
        assertThat(referenciasEnviadas()).hasSize(1);
    }

    @Test
    @DisplayName("Varios trabajadores a la vez envían cada retención una sola vez")
    void trabajadoresSimultaneos() {
        responder(aResponse().withStatus(201).withHeader("Content-Type", "application/json").withBody(CREADO)
                .withFixedDelay(200));
        for (int i = 0; i < 5; i++) {
            abono("CDJ-AB-" + i, cuenta, 10).expectStatus().isOk();
        }
        Flux.range(0, 12).flatMap(i -> consignador.procesarSiguiente(), 12).blockLast();
        assertThat(referenciasEnviadas()).hasSize(6).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("Ley 1581: los registros no llevan documento, cuenta ni credencial completos")
    void registrosSinDatosPersonales(CapturedOutput registro) {
        responder(aResponse().withStatus(422).withHeader("Content-Type", "application/json")
                .withBody("{\"motivo\":\"%s inválido\"}".formatted(documento)));
        procesar();
        orden("X", documento.replace(" ", "-"), "EJECUTIVA", 10).expectStatus().isBadRequest();
        abono("X", cuenta, -1).expectStatus().isBadRequest();
        assertThat(registro.getAll()).contains("****" + cuenta.substring(cuenta.length() - 4))
                .doesNotContain(cuenta, documento.substring(3), "clave-de-prueba");
    }

    private boolean procesar() {
        return consignador.procesarSiguiente().block();
    }

    private void responder(ResponseDefinitionBuilder respuesta) {
        CDJ.stubFor(post(urlPathEqualTo("/v1/depositos")).willReturn(respuesta));
    }

    private void consultaDevuelve(String json) {
        CDJ.stubFor(get(urlPathEqualTo("/v1/depositos")).withQueryParam("referencia", equalTo(referencia()))
                .withHeader("X-Api-Key", equalTo("clave-de-prueba")).willReturn(okJson(json)));
    }

    /** Simula que pasaron dos horas: más que la espera máxima y que los 30 minutos de la CDJ. */
    private void adelantarReloj() {
        ejecutar("""
                UPDATE movimiento SET proximo_intento_en = proximo_intento_en - interval '2 hours',
                       ultimo_envio_en = ultimo_envio_en - interval '2 hours' WHERE oficio = '%s'""".formatted(oficio));
    }

    private void esperarEstado(String estado) {
        http.get().uri("/ordenes/" + oficio).header("X-Consumidor", "EMBARGOS").exchange().expectBody()
                .jsonPath("$.retenciones[0].estadoDeposito").isEqualTo(estado);
    }

    private String referencia() {
        return db.sql("SELECT referencia::text FROM movimiento WHERE oficio = '" + oficio + "'")
                .map(f -> f.get(0, String.class)).one().block();
    }

    private java.util.List<String> referenciasEnviadas() {
        return CDJ.findAll(postRequestedFor(urlPathEqualTo("/v1/depositos"))).stream()
                .map(s -> s.getBodyAsString().replaceAll(".*\"referencia\":\"([^\"]+)\".*", "$1")).toList();
    }

    private void ejecutar(String sql) {
        db.sql(sql).then().block();
    }
}
