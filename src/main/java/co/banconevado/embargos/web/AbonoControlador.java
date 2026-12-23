package co.banconevado.embargos.web;

import co.banconevado.embargos.aplicacion.AbonoServicio;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
class AbonoControlador {

    record AbonoSolicitudRecord(@NotBlank @Size(max = 64) String idAbono,
                          @NotNull @Positive @Max(1_000_000_000_000_000L) Long valor) {
    }

    record AbonoRespuestaRecord(String idAbono, long valor, long valorRetenido, long saldoDisponible) {
    }

    private final AbonoServicio servicio;

    AbonoControlador(AbonoServicio servicio) {
        this.servicio = servicio;
    }

    @PostMapping("/cuentas/{numero}/abonos")
    Mono<AbonoRespuestaRecord> recibir(@PathVariable("numero") String numero, @Valid @RequestBody AbonoSolicitudRecord solicitud) {
        return servicio.recibir(numero, solicitud.idAbono(), solicitud.valor())
                .map(a -> new AbonoRespuestaRecord(a.idAbono(), a.valor(), a.valorRetenido(), a.saldoDisponible()));
    }
}
