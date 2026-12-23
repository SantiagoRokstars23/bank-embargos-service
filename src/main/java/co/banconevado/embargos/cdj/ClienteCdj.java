package co.banconevado.embargos.cdj;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/** Traduce el contrato de la CDJ a resultados. No reintenta: esa decisión es del Consignador. */
@Component
@EnableConfigurationProperties(CdjPropiedadesRecord.class)
public class ClienteCdj {

    public sealed interface Resultado {
        record ConstituidoRecord(String numeroDeposito) implements Resultado { }

        record RechazadoRecord(String motivo) implements Resultado { }

        /** 503: la CDJ garantiza que el depósito no se constituyó. */
        record NoDisponibleRecord() implements Resultado { }

        /** 401 o 403: ningún envío funcionará hasta corregir la configuración. */
        record CredencialInvalidaRecord() implements Resultado { }

        /** Corte, vencimiento o respuesta inesperada: pudo haberse constituido. */
        record InciertoRecord(String causa) implements Resultado { }
    }

    record SolicitudRecord(UUID referencia, String oficio, String documento, long valor) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DepositoRecord(String numeroDeposito) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RechazoRecord(String motivo) {
    }

    private final WebClient web;
    private final CdjPropiedadesRecord propiedades;

    public ClienteCdj(CdjPropiedadesRecord propiedades) {
        this.propiedades = propiedades;
        // Reactor Netty repite por su cuenta algunas solicitudes cortadas; aquí cada envío debe quedar registrado.
        this.web = WebClient.builder().baseUrl(propiedades.url())
                .defaultHeader("X-Api-Key", propiedades.apiKey())
                .clientConnector(new ReactorClientHttpConnector(HttpClient.create().disableRetry(true)))
                .build();
    }

    public Mono<Resultado> depositar(UUID referencia, String oficio, String documento, long valor) {
        return web.post().uri("/v1/depositos").bodyValue(new SolicitudRecord(referencia, oficio, documento, valor))
                .exchangeToMono(this::interpretar)
                .timeout(propiedades.tiempoMaximo())
                .onErrorResume(e -> Mono.just(new Resultado.InciertoRecord(e.getClass().getSimpleName())));
    }

    /** Falla con error si la CDJ no responde 200; vacía solo si confirma que no hay depósitos. */
    public Mono<List<String>> consultar(UUID referencia) {
        return web.get().uri(u -> u.path("/v1/depositos").queryParam("referencia", referencia).build())
                .retrieve().bodyToFlux(DepositoRecord.class).map(DepositoRecord::numeroDeposito).collectList()
                .timeout(propiedades.tiempoMaximo());
    }

    static boolean esCredencialInvalida(Throwable error) {
        return error instanceof WebClientResponseException e
                && (e.getStatusCode().value() == 401 || e.getStatusCode().value() == 403);
    }

    private Mono<Resultado> interpretar(ClientResponse respuesta) {
        return switch (respuesta.statusCode().value()) {
            case 201 -> respuesta.bodyToMono(DepositoRecord.class)
                    .filter(d -> d.numeroDeposito() != null)
                    .<Resultado>map(d -> new Resultado.ConstituidoRecord(d.numeroDeposito()))
                    .defaultIfEmpty(new Resultado.InciertoRecord("201 sin numeroDeposito"));
            case 422 -> respuesta.bodyToMono(RechazoRecord.class)
                    .<Resultado>map(r -> new Resultado.RechazadoRecord(r.motivo() == null ? "sin motivo" : r.motivo()))
                    .defaultIfEmpty(new Resultado.RechazadoRecord("sin motivo"));
            case 503 -> respuesta.releaseBody().thenReturn(new Resultado.NoDisponibleRecord());
            case 401, 403 -> respuesta.releaseBody().thenReturn(new Resultado.CredencialInvalidaRecord());
            default -> respuesta.releaseBody()
                    .thenReturn(new Resultado.InciertoRecord("HTTP " + respuesta.statusCode().value()));
        };
    }
}
