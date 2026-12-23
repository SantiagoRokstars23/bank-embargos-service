package co.banconevado.embargos.web;

import co.banconevado.embargos.aplicacion.OrdenServicio;
import co.banconevado.embargos.aplicacion.OrdenServicio.OrdenDetalladaRecord;
import co.banconevado.embargos.dominio.EstadoOrdenEnum;
import co.banconevado.embargos.dominio.TipoOrdenEnum;
import co.banconevado.embargos.persistencia.MovimientoRepositorio.RetencionConsignableRecord;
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

    record OrdenSolicitudRecord(@NotBlank @Size(max = 64) String oficio,
                          @NotNull @Pattern(regexp = "[A-Z]{2,3} [0-9]{4,15}") String documento,
                          @NotNull TipoOrdenEnum tipo,
                          @NotNull @Positive @Max(1_000_000_000_000_000L) Long valor) {
    }

    record OrdenRespuestaRecord(String oficio, String documento, TipoOrdenEnum tipo, long valor, long valorRetenido,
                          EstadoOrdenEnum estado, List<RetencionConsignableRecord> retenciones) {

        static OrdenRespuestaRecord de(OrdenDetalladaRecord detalle) {
            var o = detalle.orden();
            return new OrdenRespuestaRecord(o.oficio(), o.documento(), o.tipo(), o.valor(), o.retenido(), o.estado(),
                    detalle.retenciones());
        }
    }

    private final OrdenServicio servicio;

    OrdenControlador(OrdenServicio servicio) {
        this.servicio = servicio;
    }

    @PostMapping
    Mono<ResponseEntity<OrdenRespuestaRecord>> registrar(@Valid @RequestBody OrdenSolicitudRecord s) {
        return servicio.registrar(s.oficio(), s.documento(), s.tipo(), s.valor())
                .map(r -> ResponseEntity.status(r.nueva() ? HttpStatus.CREATED : HttpStatus.OK)
                        .body(OrdenRespuestaRecord.de(r.detalle())));
    }

    @GetMapping("/{oficio}")
    Mono<OrdenRespuestaRecord> consultar(@PathVariable("oficio") String oficio) {
        return servicio.consultar(oficio).map(OrdenRespuestaRecord::de);
    }
}
