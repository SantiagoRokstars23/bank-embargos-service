package co.banconevado.embargos.web;

import co.banconevado.embargos.aplicacion.OrdenServicio;
import co.banconevado.embargos.aplicacion.OrdenServicio.OrdenDetallada;
import co.banconevado.embargos.dominio.EstadoOrden;
import co.banconevado.embargos.dominio.TipoOrden;
import co.banconevado.embargos.persistencia.MovimientoRepositorio.RetencionConsignable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/ordenes")
class OrdenControlador {

    record OrdenSolicitud(@NotBlank @Size(max = 64) String oficio,
                          @NotNull @Pattern(regexp = "[A-Z]{2,3} [0-9]{4,15}") String documento,
                          @NotNull TipoOrden tipo,
                          @NotNull @Positive @Max(1_000_000_000_000_000L) Long valor) {
    }

    record OrdenRespuesta(String oficio, String documento, TipoOrden tipo, long valor, long valorRetenido,
                          EstadoOrden estado, List<RetencionConsignable> retenciones) {

        static OrdenRespuesta de(OrdenDetallada detalle) {
            var o = detalle.orden();
            return new OrdenRespuesta(o.oficio(), o.documento(), o.tipo(), o.valor(), o.retenido(), o.estado(),
                    detalle.retenciones());
        }
    }

    private final OrdenServicio servicio;

    OrdenControlador(OrdenServicio servicio) {
        this.servicio = servicio;
    }

    @PostMapping
    Mono<ResponseEntity<OrdenRespuesta>> registrar(@Valid @RequestBody OrdenSolicitud s) {
        return servicio.registrar(s.oficio(), s.documento(), s.tipo(), s.valor())
                .map(r -> ResponseEntity.status(r.nueva() ? HttpStatus.CREATED : HttpStatus.OK)
                        .body(OrdenRespuesta.de(r.detalle())));
    }

    @GetMapping("/{oficio}")
    Mono<OrdenRespuesta> consultar(@PathVariable("oficio") String oficio) {
        return servicio.consultar(oficio).map(OrdenRespuesta::de);
    }
}
