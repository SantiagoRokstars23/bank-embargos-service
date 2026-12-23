package co.banconevado.embargos.web;

import co.banconevado.embargos.aplicacion.NegocioException;
import co.banconevado.embargos.persistencia.ErroresTransitorios;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.reactive.result.method.annotation.ResponseEntityExceptionHandler;

/** Las solicitudes mal formadas (400) las resuelve la clase base. */
@RestControllerAdvice
class ManejadorErrores extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ManejadorErrores.class);

    @ExceptionHandler
    ResponseEntity<ProblemDetail> negocio(NegocioException e) {
        HttpStatus estado = switch (e.codigo()) {
            case CLIENTE_NO_EXISTE -> HttpStatus.UNPROCESSABLE_ENTITY;
            case CUENTA_NO_EXISTE, ORDEN_NO_EXISTE -> HttpStatus.NOT_FOUND;
            case OFICIO_EN_CONFLICTO, ABONO_EN_CONFLICTO -> HttpStatus.CONFLICT;
        };
        return respuesta(estado, e.codigo().name(), e.getMessage());
    }

    /**
     * Sin este método, Spring registraría la ruta, que lleva el número de cuenta completo.
     * Tampoco se registra el mensaje de la excepción, que puede traer datos.
     */
    @ExceptionHandler
    ResponseEntity<ProblemDetail> inesperado(Exception e) {
        if (ErroresTransitorios.es(e)) {
            log.warn("Base de datos ocupada o sin conexión: {}", e.getClass().getName());
            return respuesta(HttpStatus.SERVICE_UNAVAILABLE, "REINTENTAR", "Ocupado; repita la solicitud");
        }
        log.error("Error no controlado: {} en {}", e.getClass().getName(),
                e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "origen desconocido");
        return respuesta(HttpStatus.INTERNAL_SERVER_ERROR, "ERROR_INTERNO", "Error interno");
    }

    private static ResponseEntity<ProblemDetail> respuesta(HttpStatus estado, String codigo, String detalle) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(estado, detalle);
        problema.setProperty("codigo", codigo);
        // Evita que Spring complete "instance" con la ruta, que lleva la cuenta.
        problema.setInstance(java.net.URI.create("about:blank"));
        return ResponseEntity.status(estado).body(problema);
    }
}
